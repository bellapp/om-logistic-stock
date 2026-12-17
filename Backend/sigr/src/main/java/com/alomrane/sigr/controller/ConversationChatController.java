package com.alomrane.sigr.controller;

import com.alomrane.sigr.chat.ChatRateLimiter;
import com.alomrane.sigr.config.SecurityUtils;
import com.alomrane.sigr.dto.request.MessageRequest;
import com.alomrane.sigr.dto.request.TitreRequest;
import com.alomrane.sigr.dto.response.ConversationDto;
import com.alomrane.sigr.dto.response.EnvoiMessageResponse;
import com.alomrane.sigr.dto.response.MessageChatDto;
import com.alomrane.sigr.model.Utilisateur;
import com.alomrane.sigr.service.ConversationChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Discussions de l'assistant IA : chaque utilisateur ne voit et ne modifie que les siennes. */
@RestController
@RequestMapping("/api/chat/conversations")
@RequiredArgsConstructor
public class ConversationChatController {

    private final ConversationChatService service;
    private final SecurityUtils securityUtils;
    private final ChatRateLimiter limiteur;

    @GetMapping
    public List<ConversationDto> lister() {
        return service.lister(securityUtils.getCurrentUser());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationDto creer() {
        return service.creer(securityUtils.getCurrentUser());
    }

    @GetMapping("/{id}/messages")
    public List<MessageChatDto> messages(@PathVariable Long id) {
        return service.lireMessages(securityUtils.getCurrentUser(), id);
    }

    @PostMapping("/{id}/messages")
    public EnvoiMessageResponse envoyer(@PathVariable Long id, @RequestBody MessageRequest requete) {
        Utilisateur u = securityUtils.getCurrentUser();

        String texte = requete == null || requete.message() == null ? "" : requete.message().trim();
        if (texte.isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Veuillez saisir une question.");
        if (texte.length() > ConversationChatService.MAX_CARACTERES_MESSAGE)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Votre message est trop long (maximum " + ConversationChatService.MAX_CARACTERES_MESSAGE + " caractères).");
        if (!limiteur.autoriser(u.getId()))
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Vous envoyez trop de messages. Patientez quelques secondes avant de réessayer.");

        return service.envoyer(u, id, texte);
    }

    @PatchMapping("/{id}")
    public ConversationDto renommer(@PathVariable Long id, @RequestBody TitreRequest requete) {
        return service.renommer(securityUtils.getCurrentUser(), id, requete == null ? null : requete.titre());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        service.supprimer(securityUtils.getCurrentUser(), id);
        return ResponseEntity.noContent().build();
    }
}
