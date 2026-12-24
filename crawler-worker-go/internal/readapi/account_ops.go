package readapi

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
)

// 账号运维接口（需求 3.3）：
//
//	POST /internal/uaa/account/password  修改登录密码（只需新密码，UAA 不校验旧密码）
//
// 该接口不占每日章节额度：额度只在真正取正文（/internal/uaa/chapter）时校验。
//
// 478 图形验证码**不在这里处理**：2026-12-02 起取消自动取图/提交，改为
// 「触发 478 → 上报 VERIFICATION_REQUIRED → 后端停止调度该账户 → 人手动登录 UAA 提交验证码」。

type accountOpRequest struct {
	readRequest
	// Password 是改密的新密码（6–18 位）；OldPassword 只用于先登录，UAA 侧并不校验。
	Password    string `json:"password"`
	OldPassword string `json:"oldPassword"`
}

func (s *Server) prepareAccountOp(w http.ResponseWriter, r *http.Request, body *accountOpRequest) bool {
	if r.Method != http.MethodPost {
		writeError(w, http.StatusMethodNotAllowed, "只支持 POST")
		return false
	}
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxBodyBytes))
	if err := decoder.Decode(body); err != nil && !errors.Is(err, io.EOF) {
		writeError(w, http.StatusBadRequest, "请求体不是合法 JSON: "+err.Error())
		return false
	}
	return true
}

func (s *Server) handleAccountPassword(w http.ResponseWriter, r *http.Request) {
	var body accountOpRequest
	if !s.prepareAccountOp(w, r, &body) {
		return
	}
	if body.AccountID <= 0 {
		writeError(w, http.StatusBadRequest, "accountId 不能为空")
		return
	}
	if err := uaa.ValidateUaaPassword(body.Password); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	s.withAccount(r.Context(), body.AccountID, body.readRequest, w,
		func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) {
			// UAA 不校验旧密码（report §8.3）；oldPassword 为空时用库里现有密码先登录拿 token。
			oldPassword := strings.TrimSpace(body.OldPassword)
			if oldPassword == "" {
				oldPassword = account.Password
			}
			changeCtx, cancel := context.WithTimeout(ctx, 45*time.Second)
			defer cancel()
			if err := client.EditPasswordFor(changeCtx, account.LoginName, oldPassword, body.Password); err != nil {
				log.Printf("readapi change password failed account=%s err=%v", account.Label, err)
				writeError(w, http.StatusBadRequest, err.Error())
				return
			}
			// 进程内 token 缓存按 loginName 保存，改密后清掉该账户的阅读 client，下次用新密码登录。
			s.evict(account.ID)
			log.Printf("readapi change password ok account=%s", account.Label)
			writeJSON(w, http.StatusOK, map[string]any{"ok": true, "accountId": account.ID})
		})
}
