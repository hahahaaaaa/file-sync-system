package com.synccloud.filesync.reader.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** SSE 事件推送的公共小工具：连接被前端关闭时只记 debug，不让后台任务抛异常中断。 */
@Slf4j
final class ReaderSseHelper {

    private ReaderSseHelper() {
    }

    static void send(SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(payload, MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            log.debug("SSE 推送失败 event={} err={}", eventName, e.getMessage());
        }
    }
}
