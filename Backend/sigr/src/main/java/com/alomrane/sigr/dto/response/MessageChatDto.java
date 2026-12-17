package com.alomrane.sigr.dto.response;

import java.time.LocalDateTime;

/** {@code role} vaut « user » ou « assistant ». */
public record MessageChatDto(Long id, String role, String contenu, LocalDateTime date) {}
