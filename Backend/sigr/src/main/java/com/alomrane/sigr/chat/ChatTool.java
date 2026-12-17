package com.alomrane.sigr.chat;

import com.alomrane.sigr.model.Utilisateur;
import com.alomrane.sigr.model.enums.RoleUtilisateur;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Set;

/**
 * Un « outil » que le LLM peut appeler (function calling).
 * Le contrôle d'accès est fait ICI, côté serveur, à partir du rôle issu du JWT :
 * le LLM ne peut jamais élargir ses propres droits.
 */
public record ChatTool(
        String name,
        String description,
        ObjectNode parameters,          // JSON Schema des arguments
        Set<RoleUtilisateur> roles,     // rôles autorisés à utiliser l'outil
        Handler handler) {

    @FunctionalInterface
    public interface Handler {
        Object apply(Utilisateur user, JsonNode args) throws Exception;
    }

    public boolean autorise(RoleUtilisateur role) {
        return role != null && roles.contains(role);
    }
}
