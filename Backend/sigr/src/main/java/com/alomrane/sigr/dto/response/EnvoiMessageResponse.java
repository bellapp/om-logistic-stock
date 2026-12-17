package com.alomrane.sigr.dto.response;

/** Résultat de l'envoi d'un message : la discussion (titre éventuellement mis à jour) et les deux messages enregistrés. */
public record EnvoiMessageResponse(ConversationDto conversation, MessageChatDto question, MessageChatDto reponse) {}
