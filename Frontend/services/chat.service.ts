import apiClient from '@/lib/api';

export interface Conversation {
  id: number;
  titre: string;
  dateCreation: string;
  dateMiseAJour: string;
}

export interface ChatMessage {
  id: number;
  role: 'user' | 'assistant';
  contenu: string;
  date: string;
}

export interface SendResult {
  ok: boolean;
  /** Message d'erreur lisible quand ok = false. */
  erreur?: string;
  conversation?: Conversation;
  question?: ChatMessage;
  reponse?: ChatMessage;
}

const NETWORK_ERROR = "Impossible de joindre le serveur. Vérifiez votre connexion et réessayez.";

export const chatService = {
  async listConversations(): Promise<Conversation[]> {
    const res = await apiClient.get<Conversation[]>('/chat/conversations');
    return res.data;
  },

  async createConversation(): Promise<Conversation> {
    const res = await apiClient.post<Conversation>('/chat/conversations');
    return res.data;
  },

  async getMessages(id: number): Promise<ChatMessage[]> {
    const res = await apiClient.get<ChatMessage[]>(`/chat/conversations/${id}/messages`);
    return res.data;
  },

  async rename(id: number, titre: string): Promise<Conversation> {
    const res = await apiClient.patch<Conversation>(`/chat/conversations/${id}`, { titre });
    return res.data;
  },

  async remove(id: number): Promise<void> {
    await apiClient.delete(`/chat/conversations/${id}`);
  },

  /**
   * Envoie un message dans une discussion. Ne lève jamais d'exception : les erreurs (limite de débit,
   * discussion pleine, réseau…) reviennent avec un message lisible. validateStatus évite le toast
   * générique de l'intercepteur axios, l'erreur étant affichée dans la conversation.
   */
  async send(id: number, message: string): Promise<SendResult> {
    try {
      const res = await apiClient.post(
        `/chat/conversations/${id}/messages`,
        { message },
        { validateStatus: () => true, timeout: 90000 },
      );

      if (res.status === 401) {
        localStorage.removeItem('token');
        localStorage.removeItem('user');
        window.location.href = '/login';
      }

      if (res.status >= 200 && res.status < 300) {
        return { ok: true, ...res.data };
      }
      const msg = typeof res.data?.message === 'string' ? res.data.message : 'Une erreur est survenue. Réessayez plus tard.';
      return { ok: false, erreur: msg };
    } catch {
      return { ok: false, erreur: NETWORK_ERROR };
    }
  },
};
