import json
import os
import re
import subprocess
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MANAGER = os.environ.get("MANAGER_URL", "http://cloakbrowser-manager:8080").rstrip("/")
MANAGER_TOKEN = os.environ.get("MANAGER_TOKEN", "").strip()
DEFAULT_CHROME_HEIGHT = float(os.environ.get("CHROME_HEIGHT", "131"))


def manager_json(path):
    request = urllib.request.Request(MANAGER + path)
    if MANAGER_TOKEN:
        request.add_header("Authorization", "Bearer " + MANAGER_TOKEN)
    with urllib.request.urlopen(request, timeout=10) as resp:
        return json.loads(resp.read().decode())


def display_for(profile_id):
    status = manager_json("/api/profiles/" + profile_id + "/status")
    display = str(status.get("display") or "")
    if not display.startswith(":"):
        raise RuntimeError("profile display unavailable: " + str(status))
    return display


def ensure_socket(display):
    number = display.lstrip(":")
    target = "/proc/1/root/tmp/.X11-unix/X" + number
    if not os.path.exists(target):
        raise RuntimeError("X11 socket not found: " + target)
    os.makedirs("/tmp/.X11-unix", exist_ok=True)
    link = "/tmp/.X11-unix/X" + number
    if os.path.islink(link) or os.path.exists(link):
        os.remove(link)
    os.symlink(target, link)


def xdotool(display, *args):
    env = dict(os.environ)
    env["DISPLAY"] = display
    result = subprocess.run(["xdotool", *args], env=env, capture_output=True, text=True, timeout=10)
    if result.returncode != 0:
        raise RuntimeError((result.stderr or result.stdout).strip())
    return result.stdout


def parse_shell_values(output):
    return dict(re.findall(r"^(\w+)=(.+)$", output, re.M))


def chromium_windows(display):
    workspace = xdotool(display, "search", "--name", "Chromium")
    windows = []
    for window_id in (line.strip() for line in workspace.splitlines()):
        if not window_id:
            continue
        try:
            geometry = parse_shell_values(xdotool(display, "getwindowgeometry", "--shell", window_id))
        except RuntimeError:
            continue
        windows.append(
            {
                "id": window_id,
                "x": int(geometry.get("X", 0)),
                "y": int(geometry.get("Y", 0)),
                "width": int(geometry.get("WIDTH", 0)),
                "height": int(geometry.get("HEIGHT", 0)),
            }
        )
    return windows


def pointer_position(display):
    values = parse_shell_values(xdotool(display, "getmouselocation", "--shell"))
    return int(values.get("X", 0)), int(values.get("Y", 0))


def click(profile_id, css_x, css_y, chrome_height=None, window_id=None):
    display = display_for(profile_id)
    ensure_socket(display)
    candidates = chromium_windows(display)
    if not candidates:
        raise RuntimeError("Chromium window not found")
    chosen = None
    if window_id:
        chosen = next((item for item in candidates if item["id"] == str(window_id)), None)
    if chosen is None:
        # Chromium 会额外创建一个很小的 "Chromium clipboard" 窗口；
        # 按面积选最大的真实浏览器窗口，避免点进不可见的辅助窗口。
        chosen = max(candidates, key=lambda item: item["width"] * item["height"])
    offset = DEFAULT_CHROME_HEIGHT
    if chrome_height is not None and float(chrome_height) > 0:
        offset = float(chrome_height)
    x = chosen["x"] + int(round(float(css_x)))
    y = chosen["y"] + int(round(offset + float(css_y)))

    # 没有窗口管理器时 windowactivate 会失败，windowraise 仍然有效；
    # 两者都是 best-effort，失败只记录，不阻断点击。
    raised = False
    try:
        xdotool(display, "windowraise", chosen["id"])
        raised = True
    except RuntimeError:
        pass
    try:
        xdotool(display, "windowfocus", chosen["id"])
    except RuntimeError:
        pass

    xdotool(display, "mousemove", str(x), str(y))
    xdotool(display, "click", "1")
    pointer_x, pointer_y = pointer_position(display)
    print(
        "click profile=%s display=%s window=%s geometry=(%d,%d %dx%d) raised=%s "
        "chrome=%.0f css=(%.1f,%.1f) x11=(%d,%d) pointer=(%d,%d) candidates=%d"
        % (
            profile_id,
            display,
            chosen["id"],
            chosen["x"],
            chosen["y"],
            chosen["width"],
            chosen["height"],
            raised,
            offset,
            float(css_x),
            float(css_y),
            x,
            y,
            pointer_x,
            pointer_y,
            len(candidates),
        ),
        flush=True,
    )
    return {
        "display": display,
        "window": chosen["id"],
        "window_x": chosen["x"],
        "window_y": chosen["y"],
        "width": chosen["width"],
        "height": chosen["height"],
        "chrome_height": offset,
        "x": x,
        "y": y,
        "pointer_x": pointer_x,
        "pointer_y": pointer_y,
        "candidates": candidates,
    }


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        print(fmt % args, flush=True)

    def do_GET(self):
        self.reply(200, {"ok": True, "service": "x11-click"})

    def do_POST(self):
        try:
            length = int(self.headers.get("Content-Length", "0"))
            body = json.loads(self.rfile.read(length) or b"{}")
            result = click(
                str(body["profile_id"]),
                float(body["x"]),
                float(body["y"]),
                chrome_height=body.get("chrome_height"),
                window_id=body.get("window_id"),
            )
            self.reply(200, {"ok": True, **result})
        except Exception as exc:  # noqa: BLE001 - helper 需要把任何失败回传给 worker
            self.reply(500, {"ok": False, "error": str(exc)})

    def reply(self, status, payload):
        data = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8090), Handler).serve_forever()
