import { useMutation } from "@tanstack/react-query";
import { Sparkles } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { Button } from "../ui/button";
import { Badge } from "../ui/primitives";

interface ApprovalSummary { mode: "AI" | "DETERMINISTIC"; summary: string; recommendation: string; notices: string[] }

/** Optional AI narration of the deterministic review. It recommends; it never decides. */
export function AiApprovalSummary({ requestId }: { requestId: string }) {
  const m = useMutation({ mutationFn: () => api<ApprovalSummary>(`/ai/approvals/${requestId}/summary`, { method: "POST" }) });
  return (
    <div className="border-t border-border px-5 py-3">
      {!m.data ? (
        <div className="flex items-center justify-between gap-3">
          <p className="text-[12.5px] text-muted">Get a plain-language summary of this review. The decision stays with you.</p>
          <Button size="sm" variant="soft" loading={m.isPending} onClick={() => m.mutate()}><Sparkles /> Summarize</Button>
        </div>
      ) : (
        <div className="space-y-1.5 text-[13px]">
          <Badge tone={m.data.mode === "AI" ? "primary" : "neutral"}><Sparkles className="h-3 w-3" /> {m.data.mode === "AI" ? "AI-generated summary" : "Deterministic summary (AI unavailable)"}</Badge>
          <p className="whitespace-pre-wrap">{m.data.summary}</p>
          <p className="text-muted"><span className="font-medium text-fg">Suggested next step:</span> {m.data.recommendation}</p>
          {m.data.notices.map((n) => <p key={n} className="text-[12px] text-subtle">{n}</p>)}
        </div>
      )}
      {m.isError && <p role="alert" className="mt-1 text-[12px] text-danger">{errorMessage(m.error)}</p>}
    </div>
  );
}
