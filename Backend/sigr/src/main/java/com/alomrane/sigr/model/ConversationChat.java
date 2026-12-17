package com.alomrane.sigr.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Une discussion avec l'assistant IA, privée à son propriétaire. */
@Entity
@Table(name = "chat_conversations",
        indexes = @Index(name = "idx_chat_conv_user", columnList = "utilisateur_id, date_mise_ajour"))
@Getter
@Setter
@NoArgsConstructor
public class ConversationChat {

    public static final String TITRE_PAR_DEFAUT = "Nouvelle discussion";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "utilisateur_id", nullable = false)
    private Utilisateur utilisateur;

    @Column(nullable = false, length = 120)
    private String titre = TITRE_PAR_DEFAUT;

    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation;

    @Column(name = "date_mise_ajour", nullable = false)
    private LocalDateTime dateMiseAJour;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (dateCreation == null) dateCreation = now;
        if (dateMiseAJour == null) dateMiseAJour = now;
    }
}
