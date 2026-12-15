import { watch } from "vue";
import { session } from "./api";

// This cache is for unsent drafts and scroll position only. Messages come from the server.
const views = new Map();
watch(() => session.account?.id, () => views.clear(), { flush: "sync" });

export function conversationId(value) {
  return typeof value === "string" && /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(value)
    ? value.toLowerCase() : null;
}

export function savedConversationView(id) {
  return session.account ? views.get(id) : undefined;
}

export function rememberConversationView(id, snapshot) {
  if (!session.account) return;
  views.delete(id);
  if (!snapshot) return;
  views.set(id, snapshot);
  if (views.size > 16) views.delete(views.keys().next().value);
}
