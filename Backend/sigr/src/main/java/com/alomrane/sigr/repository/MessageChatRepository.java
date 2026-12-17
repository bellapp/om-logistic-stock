package com.alomrane.sigr.repository;

import com.alomrane.sigr.model.MessageChat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface MessageChatRepository extends JpaRepository<MessageChat, Long> {

    List<MessageChat> findByConversationIdOrderByIdAsc(Long conversationId);

    /** Les derniers messages (du plus récent au plus ancien) pour redonner le fil au modèle. */
    List<MessageChat> findTop12ByConversationIdOrderByIdDesc(Long conversationId);

    long countByConversationId(Long conversationId);

    @Modifying
    @Transactional
    @Query("DELETE FROM MessageChat m WHERE m.conversation.id = :conversationId")
    void supprimerParConversation(@Param("conversationId") Long conversationId);
}
