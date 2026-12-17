
package com.alomrane.sigr.dto.request;

import lombok.Data;

import java.util.List;

@Data
public class ChatRequest {

    private String message;

    /** Derniers échanges pour que l'assistant garde le fil de la conversation */
    private List<Message> history;

    @Data
    public static class Message {
        private String role;
        private String content;
    }
}
