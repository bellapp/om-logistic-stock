"use client"

import { ChatWorkspace } from "@/components/chatbot/ChatWorkspace"

export default function AssistantPage() {
  return (
    <div className="space-y-4">
      <div>
        <h1 className="text-2xl font-bold text-gray-900">Assistant IA</h1>
        <p className="text-sm text-gray-500">
          Vos discussions sont enregistrées et privées : retrouvez-les à tout moment dans la liste de gauche.
        </p>
      </div>
      <ChatWorkspace />
    </div>
  )
}

