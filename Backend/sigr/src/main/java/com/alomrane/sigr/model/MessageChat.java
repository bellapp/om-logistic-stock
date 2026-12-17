package com.alomrane.sigr.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Un message d'une discussion : question de l'utilisateur ou réponse de l'assistant. */
@Entity
@Table(name = "chat_messages",
        indexes = @Index(name = "idx_chat_msg_conv", columnList = "conversation_id"))
@Getter
@Setter
@NoArgsConstructor
public class MessageChat {

    public enum Auteur { USER, ASSISTANT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private ConversationChat conversation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Auteur auteur;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String contenu;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation;

    @PrePersist
    protected void onCreate() {
        if (dateCreation == null) dateCreation = LocalDateTime.now();
    }
}
