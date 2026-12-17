package com.alomrane.sigr.chat;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limite le nombre de messages par utilisateur (fenêtre glissante d'une minute) afin de
 * protéger le quota de l'API du LLM contre les abus ou les boucles côté client.
 */
@Component
public class ChatRateLimiter {

    private static final int MAX_PAR_MINUTE = 20;
    private static final long FENETRE_MS = 60_000L;

    private final ConcurrentHashMap<Long, Deque<Long>> appels = new ConcurrentHashMap<>();

    public boolean autoriser(Long utilisateurId) {
        long maintenant = System.currentTimeMillis();
        Deque<Long> file = appels.computeIfAbsent(utilisateurId, k -> new ArrayDeque<>());
        synchronized (file) {
            while (!file.isEmpty() && maintenant - file.peekFirst() > FENETRE_MS) file.pollFirst();
            if (file.size() >= MAX_PAR_MINUTE) return false;
            file.addLast(maintenant);
            return true;
        }
    }
}
