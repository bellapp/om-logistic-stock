package com.alomrane.sigr.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;


@Service
public class GroqService {

    private static final Logger log = LoggerFactory.getLogger(GroqService.class);

    /** Erreur d'appel au LLM (réseau, quota, réponse invalide…). */
    public static class LlmException extends Exception {
        /** Nature de l'échec, pour que l'assistant puisse répondre de façon adaptée. */
        public enum Kind { QUOTA, AUTH, AUTRE }

        private final Kind kind;

        public LlmException(String message, Throwable cause) { this(message, Kind.AUTRE, cause); }
        public LlmException(String message) { this(message, Kind.AUTRE, null); }
        public LlmException(String message, Kind kind, Throwable cause) { super(message, cause); this.kind = kind; }

        public Kind getKind() { return kind; }
    }

    private static final int MAX_ESSAIS = 3;
    private static final long ATTENTE_MAX_MS = 8000;

    private final ObjectMapper mapper = new ObjectMapper();
    private final RestTemplate restTemplate;
    private final String apiKey;
    private final String url;
    private final String model;
    private final String modeleSecours;

    public GroqService(@Value("${groq.api.key:}") String apiKey,
                       @Value("${chat.llm.url:https://api.groq.com/openai/v1/chat/completions}") String url,
                       @Value("${chat.llm.model:openai/gpt-oss-120b}") String model,
                       @Value("${chat.llm.fallback-model:}") String modeleSecours,
                       @Value("${chat.llm.timeout-ms:30000}") int timeoutMs) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.url = url;
        this.model = model;
        this.modeleSecours = modeleSecours == null ? "" : modeleSecours.trim();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(8000);
        factory.setReadTimeout(timeoutMs);
        this.restTemplate = new RestTemplate(factory);
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    /**
     * Envoie la conversation au modèle et retourne le message de l'assistant
     * ({@code choices[0].message}) : soit {@code content}, soit {@code tool_calls}.
     *
     * @param messages conversation au format OpenAI (system / user / assistant / tool)
     * @param tools    définitions des outils (peut être null ou vide pour interdire les outils)
     */
    public JsonNode complete(ArrayNode messages, ArrayNode tools) throws LlmException {
        try {
            return appeler(model, messages, tools);
        } catch (LlmException e) {
            // Modèle principal en échec (quota, appel d'outil mal formé…) : on bascule sur le modèle de secours.
            if (e.getKind() == LlmException.Kind.AUTH || modeleSecours.isEmpty() || modeleSecours.equals(model)) throw e;
            log.warn("Modèle principal '{}' en échec ({}), bascule sur '{}'", model, e.getMessage(), modeleSecours);
            return appeler(modeleSecours, messages, tools);
        }
    }

    private JsonNode appeler(String modele, ArrayNode messages, ArrayNode tools) throws LlmException {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", modele);
        body.set("messages", messages);
        body.put("temperature", 0.2);   // réponses factuelles et stables
        body.put("max_tokens", 1200);   // les modèles « raisonnement » comptent leur réflexion dans cette limite
        if (tools != null && !tools.isEmpty()) {
            body.set("tools", tools);
            body.put("tool_choice", "auto");
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);

        String corpsJson;
        try {
            corpsJson = mapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new LlmException("Requête LLM invalide", e);
        }

        Exception derniere = null;
        LlmException.Kind nature = LlmException.Kind.AUTRE;
        for (int essai = 1; essai <= MAX_ESSAIS; essai++) {
            try {
                String reponse = restTemplate.postForObject(url, new HttpEntity<>(corpsJson, headers), String.class);
                JsonNode message = mapper.readTree(reponse == null ? "{}" : reponse).at("/choices/0/message");
                if (message.isMissingNode() || message.isNull()) throw new LlmException("Réponse du LLM inattendue");
                return message;
            } catch (LlmException e) {
                throw e;
            } catch (HttpStatusCodeException e) {
                int code = e.getStatusCode().value();
                String corps = e.getResponseBodyAsString();
                // On journalise le CORPS de l'erreur : c'est lui qui dit pourquoi Groq refuse (quota, outil mal formé…).
                log.warn("Appel LLM échoué (essai {}/{}) : HTTP {} - {}", essai, MAX_ESSAIS, code, abreger(corps));
                derniere = e;
                if (code == 401 || code == 403) {
                    throw new LlmException("Clé API refusée par le service d'IA", LlmException.Kind.AUTH, e);
                }
                if (code == 429 || code == 413) {
                    nature = LlmException.Kind.QUOTA;
                    if (essai < MAX_ESSAIS) attendre(delaiRetryAfter(e));
                } else if (code == 400 && corps != null && corps.contains("tool_use_failed")) {
                    // Le modèle a mal formé son appel d'outil : une nouvelle tentative suffit en général.
                } else if (essai < MAX_ESSAIS) {
                    // Autre refus ponctuel (400 « génération invalide », 5xx…) : comme dans la version d'origine,
                    // on réessaie, car ces erreurs de Groq sont le plus souvent passagères.
                    attendre(code >= 500 ? 1000 : 400);
                }
            } catch (Exception e) {
                derniere = e;
                log.warn("Appel LLM échoué (essai {}/{}) : {}", essai, MAX_ESSAIS, e.getMessage());
                if (essai < MAX_ESSAIS) attendre(1000);
            }
        }
        throw new LlmException("Le service d'IA est indisponible", nature, derniere);
    }

    /** Délai demandé par Groq (en-tête Retry-After, en secondes), borné pour ne pas bloquer l'utilisateur. */
    private static long delaiRetryAfter(HttpStatusCodeException e) {
        try {
            String v = e.getResponseHeaders() == null ? null : e.getResponseHeaders().getFirst("retry-after");
            if (v != null) return Math.min(ATTENTE_MAX_MS, (long) (Double.parseDouble(v.trim()) * 1000) + 200);
        } catch (Exception ignore) { /* valeur illisible : délai par défaut */ }
        return 2000;
    }

    private static void attendre(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String abreger(String s) {
        if (s == null) return "";
        return s.length() <= 400 ? s : s.substring(0, 400) + "…";
    }
}
