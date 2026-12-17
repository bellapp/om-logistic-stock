package com.alomrane.sigr.repository;

import com.alomrane.sigr.model.CommandeAchat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import com.alomrane.sigr.model.enums.StatutCommande;
import java.util.List;

@Repository
public interface CommandeAchatRepository extends JpaRepository<CommandeAchat, Long>, JpaSpecificationExecutor<CommandeAchat> {
    // Pour la génération de référence
    long countByReferenceStartingWith(String prefix);

    //chat
    long countByStatut(StatutCommande statut);

    List<CommandeAchat> findTop10ByStatutOrderByDateCommandeAsc(StatutCommande statut);
}