"use client"

import { useCallback, useEffect, useMemo, useRef, useState } from "react"
import {
  Bot, Check, Database, Loader2, Menu, MessageSquarePlus, Pencil, Search, Send, Sparkles, Trash2, X,
} from "lucide-react"
import { toast } from "sonner"
import { useAuth } from "@/context/AuthContext"
import { chatService, type ChatMessage, type Conversation } from "@/services/chat.service"
import { cn } from "@/lib/utils"
import { MarkdownLite } from "./MarkdownLite"

/** Message affiché : soit enregistré en base, soit local (erreur non persistée). */
interface Msg extends ChatMessage {
  erreur?: boolean
  enAttente?: boolean
}

const MAX_LEN = 1000

const SUGGESTIONS: Record<string, string[]> = {
  EMPLOYE: [
    "Où en sont mes demandes ?",
    "Combien d'articles sont en rupture de stock ?",
    "Comment faire une demande de matériel ?",
    "Ai-je des tickets de support ouverts ?",
  ],
  CHEF_SERVICE: [
    "Quelles demandes dois-je valider ?",
    "Résumé des demandes de mon équipe",
    "Où en sont mes propres demandes ?",
    "Comment valider une demande ?",
  ],
  RESPONSABLE_LOGISTIQUE: [
    "Quels produits sont en rupture ?",
    "Quelles alertes de stock sont actives ?",
    "Quelles demandes sont à préparer ?",
    "Le journal des mouvements est-il intègre ?",
  ],
  ADMIN_SI: [
    "Combien de tickets de support sont en attente ?",
    "Que peut faire chaque rôle ?",
    "Comment créer un utilisateur ?",
    "Le journal des mouvements est-il intègre ?",
  ],
}

const heure = (iso: string) =>
  new Date(iso).toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" })

/** Regroupe les discussions comme les messageries : Aujourd'hui, Hier, 7 derniers jours, Plus ancien. */
function groupe(conv: Conversation[]): { label: string; items: Conversation[] }[] {
  const debutJour = new Date(); debutJour.setHours(0, 0, 0, 0)
  const jour = 86_400_000
  const groupes = new Map<string, Conversation[]>()
  for (const c of conv) {
    const d = new Date(c.dateMiseAJour).getTime()
    const label =
      d >= debutJour.getTime() ? "Aujourd'hui"
      : d >= debutJour.getTime() - jour ? "Hier"
      : d >= debutJour.getTime() - 7 * jour ? "7 derniers jours"
      : "Plus ancien"
    groupes.set(label, [...(groupes.get(label) ?? []), c])
  }
  return ["Aujourd'hui", "Hier", "7 derniers jours", "Plus ancien"]
    .filter((l) => groupes.has(l))
    .map((l) => ({ label: l, items: groupes.get(l)! }))
}

export function ChatWorkspace() {
  const { user } = useAuth()
  const memoKey = `sigr-chat-active-${user?.loginLdap ?? "anon"}`

  const [conversations, setConversations] = useState<Conversation[]>([])
  const [activeId, setActiveId] = useState<number | null>(null)
  const [messages, setMessages] = useState<Msg[]>([])
  const [input, setInput] = useState("")
  const [recherche, setRecherche] = useState("")
  const [chargementListe, setChargementListe] = useState(true)
  const [chargementMessages, setChargementMessages] = useState(false)
  const [envoi, setEnvoi] = useState(false)
  const [renommageId, setRenommageId] = useState<number | null>(null)
  const [brouillonTitre, setBrouillonTitre] = useState("")
  const [listeMobile, setListeMobile] = useState(false)

  const finRef = useRef<HTMLDivElement>(null)
  const saisieRef = useRef<HTMLTextAreaElement>(null)
  /** Évite qu'un chargement lent écrase la discussion ouverte entre-temps. */
  const chargementCourant = useRef<number | null>(null)

  const active = conversations.find((c) => c.id === activeId) ?? null

  // ── Chargement initial : liste des discussions + dernière discussion ouverte
  useEffect(() => {
    let annule = false
    ;(async () => {
      try {
        const liste = await chatService.listConversations()
        if (annule) return
        setConversations(liste)
        const memo = Number(localStorage.getItem(memoKey))
        if (memo && liste.some((c) => c.id === memo)) ouvrir(memo)
      } catch {
        /* l'intercepteur axios affiche déjà l'erreur */
      } finally {
        if (!annule) setChargementListe(false)
      }
    })()
    return () => { annule = true }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [memoKey])

  useEffect(() => {
    finRef.current?.scrollIntoView({ behavior: "smooth", block: "end" })
  }, [messages, envoi])

  const ouvrir = useCallback(async (id: number) => {
    setActiveId(id)
    setListeMobile(false)
    setRenommageId(null)
    try { localStorage.setItem(memoKey, String(id)) } catch {}
    chargementCourant.current = id
    setChargementMessages(true)
    try {
      const msgs = await chatService.getMessages(id)
      if (chargementCourant.current === id) setMessages(msgs)
    } catch {
      if (chargementCourant.current === id) setMessages([])
    } finally {
      if (chargementCourant.current === id) setChargementMessages(false)
    }
  }, [memoKey])

  const nouvelleDiscussion = () => {
    chargementCourant.current = null
    setActiveId(null)
    setMessages([])
    setInput("")
    setListeMobile(false)
    setRenommageId(null)
    try { localStorage.removeItem(memoKey) } catch {}
    saisieRef.current?.focus()
  }

  const envoyer = useCallback(async (texte: string) => {
    const contenu = texte.trim()
    if (!contenu || envoi) return
    setEnvoi(true)
    setInput("")

    const provisoire: Msg = { id: -Date.now(), role: "user", contenu, date: new Date().toISOString(), enAttente: true }
    setMessages((prev) => [...prev, provisoire])

    // La discussion n'est créée qu'au premier message : pas de discussions vides dans l'historique.
    let id = activeId
    if (id === null) {
      try {
        const c = await chatService.createConversation()
        id = c.id
        chargementCourant.current = id
        setActiveId(id)
        setConversations((prev) => [c, ...prev])
        try { localStorage.setItem(memoKey, String(id)) } catch {}
      } catch {
        setMessages((prev) => prev.filter((m) => m.id !== provisoire.id))
        setInput(contenu)
        setEnvoi(false)
        return
      }
    }

    const res = await chatService.send(id, contenu)

    if (res.ok && res.question && res.reponse && res.conversation) {
      const conv = res.conversation
      setMessages((prev) => [...prev.filter((m) => m.id !== provisoire.id), res.question!, res.reponse!])
      setConversations((prev) => [conv, ...prev.filter((c) => c.id !== conv.id)])
    } else {
      // Erreur : on garde la question à l'écran et on affiche l'erreur (non enregistrée).
      setMessages((prev) => [
        ...prev.map((m) => (m.id === provisoire.id ? { ...m, enAttente: false } : m)),
        { id: -Date.now() - 1, role: "assistant", contenu: res.erreur ?? "Une erreur est survenue.", date: new Date().toISOString(), erreur: true },
      ])
    }
    setEnvoi(false)
    saisieRef.current?.focus()
  }, [activeId, envoi, memoKey])

  const validerRenommage = async (c: Conversation) => {
    const titre = brouillonTitre.trim()
    setRenommageId(null)
    if (!titre || titre === c.titre) return
    try {
      const maj = await chatService.rename(c.id, titre)
      setConversations((prev) => prev.map((x) => (x.id === maj.id ? { ...x, titre: maj.titre } : x)))
    } catch { /* toast déjà affiché */ }
  }

  const supprimer = async (c: Conversation) => {
    if (!window.confirm(`Supprimer la discussion « ${c.titre} » ? Cette action est définitive.`)) return
    try {
      await chatService.remove(c.id)
      setConversations((prev) => prev.filter((x) => x.id !== c.id))
      if (c.id === activeId) nouvelleDiscussion()
      toast.success("Discussion supprimée")
    } catch { /* toast déjà affiché */ }
  }

  const filtrees = useMemo(() => {
    const q = recherche.trim().toLowerCase()
    return q ? conversations.filter((c) => c.titre.toLowerCase().includes(q)) : conversations
  }, [conversations, recherche])
  const groupes = useMemo(() => groupe(filtrees), [filtrees])

  const suggestions = SUGGESTIONS[user?.role ?? ""] ?? SUGGESTIONS.EMPLOYE
  const prenom = user?.nom?.split(" ")[0] ?? ""

  return (
    <div className="relative flex h-[calc(100vh-12.5rem)] min-h-[480px] overflow-hidden rounded-xl border border-gray-200 bg-white shadow-sm">
      {/* ───────── Liste des discussions ───────── */}
      <aside
        className={cn(
          "z-10 flex w-72 shrink-0 flex-col border-r border-gray-200 bg-gray-50",
          "max-md:absolute max-md:inset-y-0 max-md:left-0 max-md:shadow-xl",
          listeMobile ? "max-md:flex" : "max-md:hidden"
        )}
      >
        <div className="space-y-3 border-b border-gray-200 p-3">
          <button
            onClick={nouvelleDiscussion}
            className="flex w-full items-center justify-center gap-2 rounded-lg bg-[#1D6F42] px-3 py-2.5 text-sm font-medium text-white transition hover:bg-[#165a35]"
          >
            <MessageSquarePlus className="h-4 w-4" /> Nouvelle discussion
          </button>
          <div className="relative">
            <Search className="pointer-events-none absolute left-2.5 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
            <input
              value={recherche}
              onChange={(e) => setRecherche(e.target.value)}
              placeholder="Rechercher une discussion"
              className="w-full rounded-lg border border-gray-300 bg-white py-2 pl-8 pr-3 text-sm outline-none focus:border-[#1D6F42] focus:ring-1 focus:ring-[#1D6F42]"
            />
          </div>
        </div>

        <div className="flex-1 overflow-y-auto p-2">
          {chargementListe && (
            <p className="flex items-center gap-2 p-3 text-sm text-gray-500">
              <Loader2 className="h-4 w-4 animate-spin" /> Chargement…
            </p>
          )}
          {!chargementListe && conversations.length === 0 && (
            <p className="p-3 text-sm text-gray-500">Aucune discussion pour le moment. Posez votre première question.</p>
          )}
          {!chargementListe && conversations.length > 0 && filtrees.length === 0 && (
            <p className="p-3 text-sm text-gray-500">Aucun résultat.</p>
          )}

          {groupes.map((g) => (
            <div key={g.label} className="mb-3">
              <p className="px-2 pb-1 text-[11px] font-semibold uppercase tracking-wide text-gray-400">{g.label}</p>
              {g.items.map((c) => {
                const estActive = c.id === activeId
                const enRenommage = renommageId === c.id
                return (
                  <div
                    key={c.id}
                    className={cn(
                      "group flex items-center gap-1 rounded-lg px-2 py-2 text-sm",
                      estActive ? "bg-[#1D6F42]/10 text-[#1D6F42]" : "text-gray-700 hover:bg-gray-200/60"
                    )}
                  >
                    {enRenommage ? (
                      <>
                        <input
                          autoFocus
                          value={brouillonTitre}
                          maxLength={80}
                          onChange={(e) => setBrouillonTitre(e.target.value)}
                          onKeyDown={(e) => {
                            if (e.key === "Enter") validerRenommage(c)
                            if (e.key === "Escape") setRenommageId(null)
                          }}
                          className="min-w-0 flex-1 rounded border border-[#1D6F42] bg-white px-1.5 py-0.5 text-sm outline-none"
                        />
                        <button onClick={() => validerRenommage(c)} title="Valider" className="rounded p-1 hover:bg-white">
                          <Check className="h-3.5 w-3.5" />
                        </button>
                        <button onClick={() => setRenommageId(null)} title="Annuler" className="rounded p-1 hover:bg-white">
                          <X className="h-3.5 w-3.5" />
                        </button>
                      </>
                    ) : (
                      <>
                        <button onClick={() => ouvrir(c.id)} className="min-w-0 flex-1 truncate text-left" title={c.titre}>
                          {c.titre}
                        </button>
                        <div className="flex shrink-0 opacity-0 transition group-hover:opacity-100 max-md:opacity-100">
                          <button
                            onClick={() => { setBrouillonTitre(c.titre); setRenommageId(c.id) }}
                            title="Renommer" className="rounded p-1 hover:bg-white"
                          >
                            <Pencil className="h-3.5 w-3.5" />
                          </button>
                          <button onClick={() => supprimer(c)} title="Supprimer" className="rounded p-1 text-red-600 hover:bg-white">
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      </>
                    )}
                  </div>
                )
              })}
            </div>
          ))}
        </div>
      </aside>

      {/* ───────── Discussion ───────── */}
      <section className="flex min-w-0 flex-1 flex-col">
        <header className="flex items-center gap-3 border-b border-gray-200 px-4 py-3">
          <button onClick={() => setListeMobile((v) => !v)} className="rounded-md p-1.5 hover:bg-gray-100 md:hidden" title="Discussions">
            <Menu className="h-5 w-5" />
          </button>
          <div className="flex h-9 w-9 items-center justify-center rounded-full bg-[#1D6F42] text-white">
            <Sparkles className="h-5 w-5" />
          </div>
          <div className="min-w-0">
            <p className="truncate text-sm font-semibold text-gray-900">{active?.titre ?? "Nouvelle discussion"}</p>
            <p className="text-xs text-gray-500">Assistant SIGR · consultation en lecture seule</p>
          </div>
        </header>

        <div className="flex-1 space-y-4 overflow-y-auto bg-gray-50 px-4 py-4">
          {chargementMessages && (
            <p className="flex items-center justify-center gap-2 text-sm text-gray-500">
              <Loader2 className="h-4 w-4 animate-spin" /> Chargement de la discussion…
            </p>
          )}

          {!chargementMessages && messages.length === 0 && (
            <div className="mx-auto max-w-xl space-y-5 pt-6">
              <div className="text-center">
                <div className="mx-auto mb-3 flex h-12 w-12 items-center justify-center rounded-full bg-[#1D6F42] text-white">
                  <Bot className="h-6 w-6" />
                </div>
                <h2 className="text-lg font-semibold text-gray-900">Bonjour{prenom ? ` ${prenom}` : ""}, que puis-je faire pour vous ?</h2>
                <p className="mt-1 text-sm text-gray-500">
                  Je consulte les données du SIGR auxquelles votre profil donne accès et je vous guide dans l&apos;application.
                </p>
              </div>
              <div className="grid gap-2 sm:grid-cols-2">
                {suggestions.map((s) => (
                  <button
                    key={s}
                    onClick={() => envoyer(s)}
                    className="rounded-xl border border-gray-200 bg-white px-3 py-2.5 text-left text-sm text-gray-700 transition hover:border-[#1D6F42] hover:text-[#1D6F42]"
                  >
                    {s}
                  </button>
                ))}
              </div>
            </div>
          )}

          {messages.map((m) => (
            <div key={m.id} className={cn("flex gap-2", m.role === "user" && "flex-row-reverse")}>
              {m.role === "assistant" && (
                <div className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-[#1D6F42] text-white">
                  <Bot className="h-4 w-4" />
                </div>
              )}
              <div className={cn("max-w-[85%] md:max-w-[75%]", m.role === "user" && "flex flex-col items-end")}>
                <div
                  className={cn(
                    "rounded-2xl px-3.5 py-2.5 shadow-sm",
                    m.role === "user"
                      ? "rounded-tr-sm bg-[#1D6F42] text-white"
                      : m.erreur
                        ? "rounded-tl-sm border border-red-200 bg-red-50 text-red-800"
                        : "rounded-tl-sm bg-white text-gray-800",
                    m.enAttente && "opacity-70"
                  )}
                >
                  {m.role === "user"
                    ? <p className="whitespace-pre-wrap break-words text-sm">{m.contenu}</p>
                    : <MarkdownLite text={m.contenu} />}
                </div>
                <p className="mt-0.5 text-[10px] text-gray-400">{heure(m.date)}</p>
              </div>
            </div>
          ))}

          {envoi && (
            <div className="flex gap-2">
              <div className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-[#1D6F42] text-white">
                <Bot className="h-4 w-4" />
              </div>
              <div className="flex items-center gap-2 rounded-2xl rounded-tl-sm bg-white px-3.5 py-2.5 text-sm text-gray-500 shadow-sm">
                <Loader2 className="h-4 w-4 animate-spin" /> Je consulte le SIGR…
              </div>
            </div>
          )}
          <div ref={finRef} />
        </div>

        <form
          onSubmit={(e) => { e.preventDefault(); envoyer(input) }}
          className="border-t border-gray-200 bg-white p-3"
        >
          <div className="flex items-end gap-2">
            <textarea
              ref={saisieRef}
              value={input}
              maxLength={MAX_LEN}
              rows={1}
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); envoyer(input) }
              }}
              placeholder="Posez votre question… (Entrée pour envoyer, Maj+Entrée pour un saut de ligne)"
              className="max-h-32 min-h-[44px] flex-1 resize-none rounded-xl border border-gray-300 px-3 py-2.5 text-sm outline-none focus:border-[#1D6F42] focus:ring-1 focus:ring-[#1D6F42]"
            />
            <button
              type="submit"
              disabled={envoi || !input.trim()}
              title="Envoyer"
              className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[#1D6F42] text-white transition hover:bg-[#165a35] disabled:cursor-not-allowed disabled:opacity-40"
            >
              <Send className="h-4 w-4" />
            </button>
          </div>
          <p className="mt-1.5 flex items-center gap-1 text-[11px] text-gray-400">
            <Database className="h-3 w-3" /> Les réponses s&apos;appuient sur les données du SIGR ; vérifiez les informations importantes.
          </p>
        </form>
      </section>
    </div>
  )
}
