package com.alomrane.sigr.chat;

import com.alomrane.sigr.model.enums.RoleUtilisateur;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.text.Normalizer;
import java.util.*;

/**
 * Base de connaissances « aide à l'utilisation » (RAG léger) : fiches chargées depuis
 * resources/chat/knowledge-base.json, recherchées par recoupement de mots-clés.
 * Pour une base plus volumineuse, remplacer {@link #rechercher} par une recherche
 * vectorielle (pgvector) sans toucher au reste du chatbot.
 */
@Component
public class KnowledgeBase {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBase.class);

    public record Fiche(String id, String titre, Set<RoleUtilisateur> roles, List<String> motsCles, String contenu) {}

    private List<Fiche> fiches = List.of();

    @PostConstruct
    void charger() {
        try (InputStream in = new ClassPathResource("chat/knowledge-base.json").getInputStream()) {
            List<Map<String, Object>> brut = new ObjectMapper().readValue(in, new com.fasterxml.jackson.core.type.TypeReference<>() {});
            List<Fiche> res = new ArrayList<>();
            for (Map<String, Object> m : brut) {
                @SuppressWarnings("unchecked") List<String> roles = (List<String>) m.get("roles");
                @SuppressWarnings("unchecked") List<String> mots = (List<String>) m.get("motsCles");
                Set<RoleUtilisateur> rs = EnumSet.noneOf(RoleUtilisateur.class);
                roles.forEach(r -> rs.add(RoleUtilisateur.valueOf(r)));
                res.add(new Fiche((String) m.get("id"), (String) m.get("titre"), rs, mots, (String) m.get("contenu")));
            }
            fiches = List.copyOf(res);
            log.info("Base de connaissances chargée : {} fiches", fiches.size());
        } catch (Exception e) {
            log.error("Impossible de charger la base de connaissances du chatbot", e);
        }
    }

    /** Retourne au plus {@code max} fiches pertinentes pour ce rôle, la plus pertinente d'abord. */
    public List<Fiche> rechercher(String requete, RoleUtilisateur role, int max) {
        String q = normaliser(requete);
        if (q.isBlank()) return List.of();
        Set<String> mots = new HashSet<>(Arrays.asList(q.split("[^a-z0-9]+")));
        mots.removeIf(m -> m.length() < 3);

        record Scored(Fiche f, int score) {}
        return fiches.stream()
                .filter(f -> f.roles().contains(role))
                .map(f -> new Scored(f, score(f, q, mots)))
                .filter(s -> s.score() > 0)
                .sorted(Comparator.comparingInt(Scored::score).reversed())
                .limit(max)
                .map(Scored::f)
                .toList();
    }

    private int score(Fiche f, String q, Set<String> mots) {
        int s = 0;
        for (String k : f.motsCles()) {
            String kn = normaliser(k);
            if (q.contains(kn)) s += 3;                       // expression complète présente
            else for (String part : kn.split("[^a-z0-9]+"))
                if (part.length() >= 3 && mots.contains(part)) s += 1;
        }
        String titre = normaliser(f.titre());
        for (String m : mots) if (titre.contains(m)) s += 2;
        return s;
    }

    public static String normaliser(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }
}
