package com.alomrane.sigr.repository;

import com.alomrane.sigr.model.ConversationChat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConversationChatRepository extends JpaRepository<ConversationChat, Long> {

    List<ConversationChat> findByUtilisateurIdOrderByDateMiseAJourDescIdDesc(Long utilisateurId);

    /** Sert aussi de contrôle de propriété : une discussion d'un autre utilisateur est introuvable. */
    Optional<ConversationChat> findByIdAndUtilisateurId(Long id, Long utilisateurId);

    long countByUtilisateurId(Long utilisateurId);
}
