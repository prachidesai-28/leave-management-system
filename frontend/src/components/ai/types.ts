export interface Evidence {
  tool: string;
  title: string;
  summary: string | null;
  period: Record<string, unknown> | null;
  filters: Record<string, unknown> | null;
  columns: { key: string; label: string }[] | null;
  rows: Record<string, unknown>[] | null;
  facts: Record<string, unknown> | null;
  sources: { title: string; version: string; effectiveFrom: string; anchor: string; heading: string; excerpt: string }[] | null;
}

export interface Proposal {
  id: string; actionType: string; title: string; preview: Record<string, unknown>; affectedCount: number;
  requiresBulkConfirmation: boolean; status: string; expiresAt: string; confirmationPhrase: string | null;
}

export interface ChatResponse {
  conversationId: string;
  mode: "AI" | "DETERMINISTIC";
  answer: string;
  evidence: Evidence[];
  links: { label: string; path: string }[];
  navigation: { label: string; path: string } | null;
  proposals: Proposal[];
  notices: string[];
}
