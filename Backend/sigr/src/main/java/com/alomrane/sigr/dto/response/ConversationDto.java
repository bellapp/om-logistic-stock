package com.alomrane.sigr.dto.response;

import java.time.LocalDateTime;

public record ConversationDto(Long id, String titre, LocalDateTime dateCreation, LocalDateTime dateMiseAJour) {}
