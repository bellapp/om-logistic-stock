package com.alomrane.sigr.service;

import com.alomrane.sigr.dto.request.ChatRequest;
import com.alomrane.sigr.dto.response.ConversationDto;
import com.alomrane.sigr.dto.response.EnvoiMessageResponse;
import com.alomrane.sigr.dto.response.MessageChatDto;
import com.alomrane.sigr.model.ConversationChat;
import com.alomrane.sigr.model.MessageChat;
import com.alomrane.sigr.model.Utilisateur;
import com.alomrane.sigr.repository.ConversationChatRepository;
import com.alomrane.sigr.repository.MessageChatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Discussions persistées avec l'assistant. Chaque discussion appartient à un seul utilisateur :
 * toutes les méthodes passent par {@code findByIdAndUtilisateurId}, donc l'identifiant d'une
 * discussion d'autrui renvoie 404 (on ne révèle même pas son existence).
 */
@Service
@RequiredArgsConstructor
public class ConversationChatService {

    public static final int MAX_CARACTERES_MESSAGE = 1000;
    private static final int MAX_CONVERSATIONS = 100;
    private static final int MAX_MESSAGES_PAR_CONVERSATION = 200;
    private static final int LONGUEUR_TITRE_AUTO = 50;

    private final ConversationChatRepository conversations;
    private final MessageChatRepository messages;
    private final ChatService chatService;

    // ───────────────────────── Gestion des discussions ─────────────────────────

    @Transactional(readOnly = true)
    public List<ConversationDto> lister(Utilisateur u) {
        return conversations.findByUtilisateurIdOrderByDateMiseAJourDescIdDesc(u.getId())
                .stream().map(ConversationChatService::versDto).toList();
    }

    @Transactional
    public ConversationDto creer(Utilisateur u) {
        if (conversations.countByUtilisateurId(u.getId()) >= MAX_CONVERSATIONS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Vous avez atteint la limite de " + MAX_CONVERSATIONS + " discussions. Supprimez-en pour en créer une nouvelle.");
        }
        ConversationChat c = new ConversationChat();
        c.setUtilisateur(u);
        return versDto(conversations.save(c));
    }

    @Transactional(readOnly = true)
    public List<MessageChatDto> lireMessages(Utilisateur u, Long id) {
        possedee(u, id);
        return messages.findByConversationIdOrderByIdAsc(id).stream().map(ConversationChatService::versDto).toList();
    }

    @Transactional
    public ConversationDto renommer(Utilisateur u, Long id, String titre) {
        ConversationChat c = possedee(u, id);
        String t = titre == null ? "" : titre.trim().replaceAll("\\s+", " ");
        if (t.isEmpty() || t.length() > 80) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le titre doit contenir entre 1 et 80 caractères.");
        }
        c.setTitre(t);
        return versDto(conversations.save(c));
    }

    @Transactional
    public void supprimer(Utilisateur u, Long id) {
        ConversationChat c = possedee(u, id);
        messages.supprimerParConversation(c.getId());
        conversations.delete(c);
    }

    // ───────────────────────── Envoi d'un message ─────────────────────────

    /**
     * Volontairement SANS transaction englobante : l'appel au modèle peut durer plusieurs secondes
     * et ne doit pas garder une connexion à la base ouverte. Chaque {@code save} est atomique.
     * La question est enregistrée avant l'appel : elle n'est pas perdue si le service d'IA échoue.
     */
    public EnvoiMessageResponse envoyer(Utilisateur u, Long id, String texte) {
        ConversationChat c = possedee(u, id);
        if (messages.countByConversationId(id) >= MAX_MESSAGES_PAR_CONVERSATION) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cette discussion est complète. Créez une nouvelle discussion pour continuer.");
        }

        // Fil de la conversation, lu AVANT d'ajouter la nouvelle question.
        List<MessageChat> recents = new ArrayList<>(messages.findTop12ByConversationIdOrderByIdDesc(id));
        Collections.reverse(recents);
        // On retire les réponses d'erreur ET la question qui les a provoquées : sinon le modèle répond à
        // plusieurs questions d'un coup.
        List<ChatRequest.Message> historique = new ArrayList<>();
        for (int i = 0; i < recents.size(); i++) {
            MessageChat m = recents.get(i);
            boolean questionSansReponse = m.getAuteur() == MessageChat.Auteur.USER
                    && i + 1 < recents.size() && estMessageTechnique(recents.get(i + 1));
            if (questionSansReponse || estMessageTechnique(m)) continue;
            ChatRequest.Message h = new ChatRequest.Message();
            h.setRole(m.getAuteur() == MessageChat.Auteur.USER ? "user" : "assistant");
            h.setContent(m.getContenu());
            historique.add(h);
        }

        MessageChat question = enregistrer(c, MessageChat.Auteur.USER, texte);
        String reponseTexte = chatService.repondre(u, texte, historique);
        MessageChat reponse = enregistrer(c, MessageChat.Auteur.ASSISTANT, reponseTexte);

        // Le premier échange donne son titre à la discussion.
        if (ConversationChat.TITRE_PAR_DEFAUT.equals(c.getTitre())) {
            c.setTitre(titreAutomatique(texte));
        }
        c.setDateMiseAJour(LocalDateTime.now());
        c = conversations.save(c);

        return new EnvoiMessageResponse(versDto(c), versDto(question), versDto(reponse));
    }

    // ───────────────────────── Utilitaires ─────────────────────────

    /** Réponses d'erreur du système : elles ne doivent pas être rejouées au modèle comme si elles venaient de lui. */
    private static boolean estMessageTechnique(MessageChat m) {
        if (m.getAuteur() != MessageChat.Auteur.ASSISTANT || m.getContenu() == null) return false;
        String t = m.getContenu();
        return t.startsWith("Le service d'IA est momentanément indisponible")
                || t.startsWith("L'assistant est très sollicité")
                || t.startsWith("L'assistant n'est pas correctement configuré")
                || t.startsWith("Une erreur est survenue lors du traitement")
                || t.startsWith("Je n'ai pas de réponse à vous proposer");
    }

    private ConversationChat possedee(Utilisateur u, Long id) {
        return conversations.findByIdAndUtilisateurId(id, u.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Discussion introuvable."));
    }

    private MessageChat enregistrer(ConversationChat c, MessageChat.Auteur auteur, String contenu) {
        MessageChat m = new MessageChat();
        m.setConversation(c);
        m.setAuteur(auteur);
        m.setContenu(contenu);
        return messages.save(m);
    }

    static String titreAutomatique(String question) {
        String t = question.trim().replaceAll("\\s+", " ");
        if (t.length() <= LONGUEUR_TITRE_AUTO) return t;
        int coupe = t.lastIndexOf(' ', LONGUEUR_TITRE_AUTO);
        return t.substring(0, coupe > 20 ? coupe : LONGUEUR_TITRE_AUTO) + "…";
    }

    private static ConversationDto versDto(ConversationChat c) {
        return new ConversationDto(c.getId(), c.getTitre(), c.getDateCreation(), c.getDateMiseAJour());
    }

    private static MessageChatDto versDto(MessageChat m) {
        return new MessageChatDto(m.getId(), m.getAuteur() == MessageChat.Auteur.USER ? "user" : "assistant",
                m.getContenu(), m.getDateCreation());
    }
}
