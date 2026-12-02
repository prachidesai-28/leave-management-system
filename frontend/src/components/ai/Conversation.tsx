import { useEffect, useRef, useState, type FormEvent } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, motion } from "motion/react";
import { useNavigate } from "react-router";
import { ArrowUp, BadgeCheck, Bot, Database, ExternalLink, FileText, Loader2, ShieldCheck, Sparkles } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { cn } from "@/lib/utils";
import { fadeUp } from "@/lib/motion";
import { Button } from "../ui/button";
import { Badge } from "../ui/primitives";
import type { ChatResponse, Evidence, Proposal } from "./types";
import { ProposalCard } from "./ProposalCard";

interface Turn { role: "user" | "assistant"; text: string; response?: ChatResponse; error?: string }

const SUGGESTIONS = [
  "How much leave do I have available?",
  "How does Earned Leave accrue?",
  "How many leave requests are pending?",
  "Which teams have overlapping absences next week?",
  "Generate a monthly leave utilization report",
  "Open the team calendar",
];

export function Conversation({ compact = false, onNavigate, initialQuestion }: { compact?: boolean; onNavigate?: () => void; initialQuestion?: string | null }) {
  const [turns, setTurns] = useState<Turn[]>([]);
  const [input, setInput] = useState("");
  const [conversationId, setConversationId] = useState<string | null>(null);
  const endRef = useRef<HTMLDivElement>(null);
  const navigate = useNavigate();
  const qc = useQueryClient();

  const send = useMutation({
    mutationFn: (message: string) => api<ChatResponse>("/ai/chat", { method: "POST", body: { message, conversationId } }),
    onSuccess: (r) => {
      setConversationId(r.conversationId);
      setTurns((t) => [...t, { role: "assistant", text: r.answer, response: r }]);
      qc.invalidateQueries({ queryKey: ["ai", "proposals"] });
    },
    onError: (e) => setTurns((t) => [...t, { role: "assistant", text: "", error: errorMessage(e) }]),
  });

  useEffect(() => { endRef.current?.scrollIntoView({ behavior: "smooth", block: "end" }); }, [turns, send.isPending]);

  const submit = (text: string) => {
    const msg = text.trim();
    if (!msg || send.isPending) return;
    setTurns((t) => [...t, { role: "user", text: msg }]);
    setInput("");
    send.mutate(msg);
  };

  const onSubmit = (e: FormEvent) => { e.preventDefault(); submit(input); };

  // A question typed into the command search is sent once when the panel opens.
  const askedRef = useRef<string | null>(null);
  useEffect(() => {
    if (initialQuestion && askedRef.current !== initialQuestion) {
      askedRef.current = initialQuestion;
      submit(initialQuestion);
    }
  }, [initialQuestion]); // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className="flex h-full min-h-0 flex-col">
      <div className="scrollbar-thin flex-1 space-y-4 overflow-y-auto px-1 pb-4" aria-live="polite" aria-busy={send.isPending}>
        {turns.length === 0 && (
          <div className="pt-4">
            <div className="mb-4 flex items-center gap-2 text-[13px] text-muted">
              <ShieldCheck className="h-4 w-4 text-success" /> Answers use only data you are authorized to see. Figures come from the leave engine, not the model.
            </div>
            <div className={cn("grid gap-2", compact ? "grid-cols-1" : "sm:grid-cols-2")}>
              {SUGGESTIONS.map((s) => (
                <button key={s} onClick={() => submit(s)} className="rounded-xl border border-border bg-surface px-3.5 py-2.5 text-left text-[13px] text-fg transition-colors hover:border-primary/40 hover:bg-primary-soft/40">
                  {s}
                </button>
              ))}
            </div>
          </div>
        )}
        <AnimatePresence initial={false}>
          {turns.map((t, i) => (
            <motion.div key={i} variants={fadeUp} initial="hidden" animate="show" className={cn("flex", t.role === "user" ? "justify-end" : "justify-start")}>
              {t.role === "user" ? (
                <div className="max-w-[85%] rounded-2xl rounded-br-md bg-primary px-3.5 py-2 text-[13.5px] text-primary-fg">{t.text}</div>
              ) : t.error ? (
                <div role="alert" className="max-w-[90%] rounded-2xl border border-danger/30 bg-danger-soft px-3.5 py-2.5 text-[13px] text-danger">{t.error}</div>
              ) : (
                <AssistantTurn response={t.response!} onLink={(p) => { navigate(p); onNavigate?.(); }} />
              )}
            </motion.div>
          ))}
        </AnimatePresence>
        {send.isPending && (
          <div className="flex items-center gap-2 text-[13px] text-muted"><Loader2 className="h-4 w-4 animate-spin" /> Retrieving authorized data…</div>
        )}
        <div ref={endRef} />
      </div>
      <form onSubmit={onSubmit} className="relative border-t border-border pt-3">
        <label htmlFor="ai-input" className="sr-only">Ask the HR Copilot</label>
        <textarea id="ai-input" value={input} onChange={(e) => setInput(e.target.value)} maxLength={2000} rows={compact ? 2 : 3}
          onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); submit(input); } }}
          placeholder="Ask about balances, policies, approvals, reports…"
          className="w-full resize-none rounded-xl border border-border bg-surface px-3.5 py-2.5 pr-12 text-[13.5px] shadow-sm focus:border-primary focus:outline-none focus:ring-2 focus:ring-primary/20" />
        <Button type="submit" size="icon" className="absolute bottom-3.5 right-2 h-8 w-8" disabled={!input.trim()} loading={send.isPending} aria-label="Send">
          {!send.isPending && <ArrowUp />}
        </Button>
      </form>
    </div>
  );
}

function AssistantTurn({ response, onLink }: { response: ChatResponse; onLink: (path: string) => void }) {
  return (
    <div className="w-full max-w-[95%] space-y-2.5">
      <div className="rounded-2xl rounded-bl-md border border-border bg-surface px-3.5 py-3">
        <div className="mb-1.5 flex items-center gap-1.5">
          {response.mode === "AI"
            ? <Badge tone="primary"><Sparkles className="h-3 w-3" /> AI-generated summary</Badge>
            : <Badge tone="neutral"><Bot className="h-3 w-3" /> Deterministic assistant</Badge>}
        </div>
        <p className="whitespace-pre-wrap text-[13.5px] leading-relaxed">{response.answer}</p>
        {response.notices.length > 0 && (
          <ul className="mt-2 space-y-0.5">{response.notices.map((n) => <li key={n} className="text-[12px] text-muted">• {n}</li>)}</ul>
        )}
      </div>
      {response.evidence.map((e, i) => <EvidenceCard key={i} evidence={e} />)}
      {response.proposals.map((p: Proposal) => <ProposalCard key={p.id} proposal={p} />)}
      {(response.links.length > 0 || response.navigation) && (
        <div className="flex flex-wrap gap-1.5">
          {response.navigation && (
            <Button size="sm" onClick={() => onLink(response.navigation!.path)}><ExternalLink /> {response.navigation.label}</Button>
          )}
          {response.links.map((l) => (
            <Button key={l.path + l.label} size="sm" variant="secondary" onClick={() => onLink(l.path)}>{l.label}</Button>
          ))}
        </div>
      )}
    </div>
  );
}

function EvidenceCard({ evidence }: { evidence: Evidence }) {
  const rows = evidence.rows ?? [];
  return (
    <div className="overflow-hidden rounded-xl border border-success/25 bg-success-soft/30">
      <div className="flex flex-wrap items-center gap-2 border-b border-success/20 px-3.5 py-2">
        <Badge tone="success"><BadgeCheck className="h-3 w-3" /> Verified application data</Badge>
        <span className="text-[12.5px] font-medium">{evidence.title}</span>
        <span className="ml-auto flex items-center gap-1 text-[11px] text-muted"><Database className="h-3 w-3" /> {evidence.tool}</span>
      </div>
      <div className="space-y-2 px-3.5 py-2.5 text-[12.5px]">
        {(evidence.period || evidence.filters) && (
          <p className="text-muted">
            {evidence.period && Object.entries(evidence.period).map(([k, v]) => `${k}: ${String(v)}`).join(" · ")}
            {evidence.filters && Object.keys(evidence.filters).length > 0 && " · " + Object.entries(evidence.filters).map(([k, v]) => `${k}: ${String(v)}`).join(" · ")}
          </p>
        )}
        {evidence.summary && <p>{evidence.summary}</p>}
        {evidence.facts && (
          <dl className="grid grid-cols-2 gap-x-4 gap-y-1 sm:grid-cols-3">
            {Object.entries(evidence.facts).map(([k, v]) => (
              <div key={k}><dt className="text-[11px] text-muted">{k}</dt><dd className="font-medium tabular-nums">{String(v)}</dd></div>
            ))}
          </dl>
        )}
        {evidence.columns && rows.length > 0 && (
          <div className="scrollbar-thin max-h-64 overflow-auto rounded-lg border border-border bg-surface">
            <table className="w-full text-left text-[12px]">
              <thead className="sticky top-0 bg-surface-2"><tr>{evidence.columns.map((c) => <th key={c.key} className="whitespace-nowrap px-2.5 py-1.5 font-medium text-muted">{c.label}</th>)}</tr></thead>
              <tbody>
                {rows.slice(0, 50).map((r, i) => (
                  <tr key={i} className="border-t border-border">{evidence.columns!.map((c) => <td key={c.key} className="whitespace-nowrap px-2.5 py-1.5 tabular-nums">{r[c.key] == null ? "—" : String(r[c.key])}</td>)}</tr>
                ))}
              </tbody>
            </table>
            {rows.length > 50 && <p className="px-2.5 py-1.5 text-[11px] text-muted">Showing 50 of {rows.length} rows. Open the report for everything.</p>}
          </div>
        )}
        {evidence.columns && rows.length === 0 && !evidence.facts && <p className="text-muted">No matching records.</p>}
        {evidence.sources && evidence.sources.map((s) => (
          <div key={s.anchor + s.version} className="rounded-lg border border-border bg-surface px-2.5 py-2">
            <p className="flex items-center gap-1.5 text-[12px] font-medium"><FileText className="h-3.5 w-3.5 text-muted" /> {s.title} v{s.version} · {s.heading}</p>
            <p className="mt-0.5 text-[11px] text-muted">Effective {s.effectiveFrom}</p>
            <p className="mt-1 line-clamp-4 text-[12px] text-fg/90">{s.excerpt}</p>
          </div>
        ))}
      </div>
    </div>
  );
}
