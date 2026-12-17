package com.alomrane.sigr.controller;

import com.alomrane.sigr.chat.ChatRateLimiter;
import com.alomrane.sigr.config.SecurityUtils;
import com.alomrane.sigr.dto.request.ChatRequest;
import com.alomrane.sigr.dto.response.ChatResponse;
import com.alomrane.sigr.model.Utilisateur;
import com.alomrane.sigr.service.ChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private static final int MAX_CARACTERES = 1000;

    private final ChatService chatService;
    private final SecurityUtils securityUtils;
    private final ChatRateLimiter limiteur;

    @PostMapping
    public ResponseEntity<ChatResponse> chat(@RequestBody ChatRequest request) {
        Utilisateur utilisateur = securityUtils.getCurrentUser();

        String message = request.getMessage() == null ? "" : request.getMessage().trim();
        if (message.isEmpty())
            return ResponseEntity.badRequest().body(new ChatResponse("Veuillez saisir une question."));
        if (message.length() > MAX_CARACTERES)
            return ResponseEntity.badRequest().body(new ChatResponse(
                    "Votre message est trop long (maximum " + MAX_CARACTERES + " caractères)."));

        if (!limiteur.autoriser(utilisateur.getId()))
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new ChatResponse(
                    "Vous envoyez trop de messages. Patientez quelques secondes avant de réessayer."));

        return ResponseEntity.ok(new ChatResponse(
                chatService.repondre(utilisateur, message, request.getHistory())));
    }
}
