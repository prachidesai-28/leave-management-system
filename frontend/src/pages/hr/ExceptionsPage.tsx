import { useState } from "react";
import { Link } from "react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, motion } from "motion/react";
import { toast } from "sonner";
import { RefreshCw, ShieldCheck, Sparkles } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { fmtDate } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, EmptyState, ErrorState, NativeSelect, PageHeader, Skeleton, Textarea } from "@/components/ui/primitives";
import { Dialog } from "@/components/ui/dialog";

interface Exc { id: string; type: string; severity: "HIGH" | "MEDIUM" | "LOW"; status: string; subjectType: string; subjectId: string; title: string; reason: string;
  evidence: Record<string, unknown>; detectedAt: string; lastSeenAt: string; resolutionNote: string | null; version: number }
interface Summary { mode: string; narrative: string; groups: { type: string; count: number; highestSeverity: string; suggestedNextStep: string; examples: string[] }[]; notices: string[] }

const tone = { HIGH: "danger", MEDIUM: "warning", LOW: "neutral" } as const;

export function ExceptionsPage() {
  const qc = useQueryClient();
  const [status, setStatus] = useState("OPEN,ACKNOWLEDGED");
  const q = useQuery({ queryKey: ["exceptions", status], queryFn: () => api<Exc[]>(`/leave/exceptions?status=${status}`) });
  const [selected, setSelected] = useState<Exc | null>(null);
  const [note, setNote] = useState("");
  const detect = useMutation({
    mutationFn: () => api<{ open: number; created: number; autoResolved: number }>("/leave/exceptions/detect", { method: "POST" }),
    onSuccess: (r) => { toast.success(`Detection finished: ${r.created} new, ${r.autoResolved} auto-resolved, ${r.open} open`); qc.invalidateQueries({ queryKey: ["exceptions"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const summary = useMutation({ mutationFn: () => api<Summary>("/ai/exceptions/summary", { method: "POST" }), onError: (e) => toast.error(errorMessage(e)) });
  const update = useMutation({
    mutationFn: (target: string) => api(`/leave/exceptions/${selected!.id}/status`, { method: "POST", body: { status: target, note: note || null, version: selected!.version } }),
    onSuccess: () => { toast.success("Exception updated"); setSelected(null); setNote(""); qc.invalidateQueries({ queryKey: ["exceptions"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const requestLink = (e: Exc) => (e.evidence.requestId ? `/leave/requests/${String(e.evidence.requestId)}` : null);

  return (
    <>
      <PageHeader title="Issues to review" description="Objective conditions found by rules. They describe data, never people."
        actions={<>
          <Button variant="soft" loading={summary.isPending} onClick={() => summary.mutate()}><Sparkles /> Summarize</Button>
          <Button variant="secondary" loading={detect.isPending} onClick={() => detect.mutate()}><RefreshCw /> Run detection</Button>
        </>} />
      <AnimatePresence>
        {summary.data && (
          <motion.div initial={{ opacity: 0, y: -6 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }}>
            <Card className="mb-5">
              <CardHeader title="Overview" action={<Badge tone={summary.data.mode === "AI" ? "primary" : "neutral"}>{summary.data.mode === "AI" ? "AI-generated" : "Deterministic"}</Badge>} />
              <div className="space-y-3 border-t border-border px-5 py-4 text-[13px]">
                <p className="whitespace-pre-wrap">{summary.data.narrative}</p>
                <ul className="grid gap-2 sm:grid-cols-2">{summary.data.groups.map((g) => (
                  <li key={g.type} className="rounded-lg border border-border p-3">
                    <p className="flex items-center justify-between font-medium">{g.type.replaceAll("_", " ").toLowerCase()} <Badge tone={tone[g.highestSeverity as keyof typeof tone]}>{g.count}</Badge></p>
                    <p className="mt-1 text-[12px] text-muted">{g.suggestedNextStep}</p>
                  </li>
                ))}</ul>
                {summary.data.notices.map((n) => <p key={n} className="text-[12px] text-subtle">{n}</p>)}
              </div>
            </Card>
          </motion.div>
        )}
      </AnimatePresence>
      <Card>
        <div className="flex items-center gap-3 border-b border-border px-5 py-3">
          <label htmlFor="st" className="text-[12.5px] text-muted">Show</label>
          <NativeSelect id="st" className="w-52" value={status} onChange={(e) => setStatus(e.target.value)}>
            <option value="OPEN,ACKNOWLEDGED">Open & acknowledged</option><option value="RESOLVED">Resolved</option><option value="DISMISSED">Dismissed</option>
          </NativeSelect>
        </div>
        {q.isLoading ? <Skeleton className="m-5 h-40" /> : q.isError ? <ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} />
          : q.data!.length === 0 ? <EmptyState icon={<ShieldCheck />} title="Nothing here" description="No exceptions match this filter." /> : (
            <ul className="divide-y divide-border">
              {q.data!.map((e) => (
                <li key={e.id}>
                  <button onClick={() => setSelected(e)} className="flex w-full items-start gap-3 px-5 py-3 text-left hover:bg-surface-2/60">
                    <Badge tone={tone[e.severity]}>{e.severity}</Badge>
                    <div className="min-w-0 flex-1">
                      <p className="text-[13.5px] font-medium">{e.title}</p>
                      <p className="text-[12.5px] text-muted">{e.reason}</p>
                    </div>
                    <span className="shrink-0 text-[11.5px] text-subtle">{e.status.toLowerCase()} · {fmtDate(e.detectedAt, "d MMM")}</span>
                  </button>
                </li>
              ))}
            </ul>
          )}
      </Card>
      <Dialog open={!!selected} onOpenChange={(o) => !o && setSelected(null)} side="right" title={selected?.title ?? ""} description={selected?.type.replaceAll("_", " ").toLowerCase()}
        footer={selected && selected.status !== "RESOLVED" && selected.status !== "DISMISSED" && <>
          {selected.status === "OPEN" && <Button variant="secondary" loading={update.isPending} onClick={() => update.mutate("ACKNOWLEDGED")}>Acknowledge</Button>}
          <Button variant="secondary" loading={update.isPending} onClick={() => update.mutate("DISMISSED")}>Dismiss</Button>
          <Button loading={update.isPending} onClick={() => update.mutate("RESOLVED")}>Resolve</Button>
        </>}>
        {selected && (
          <div className="space-y-4 text-[13px]">
            <p>{selected.reason}</p>
            <div><p className="mb-1 text-[12px] font-medium text-muted">Evidence</p>
              <dl className="grid grid-cols-2 gap-2 rounded-lg bg-surface-2 p-3">{Object.entries(selected.evidence).map(([k, v]) => (
                <div key={k}><dt className="text-[11px] text-muted">{k}</dt><dd className="break-all font-medium">{Array.isArray(v) ? v.join(", ") : String(v)}</dd></div>))}</dl></div>
            {requestLink(selected) && <Link className="text-primary hover:underline" to={requestLink(selected)!}>Open the request →</Link>}
            {selected.resolutionNote && <p className="text-muted">Note: {selected.resolutionNote}</p>}
            {selected.status !== "RESOLVED" && selected.status !== "DISMISSED" && (
              <div className="space-y-1.5"><label htmlFor="note" className="font-medium">Resolution note</label>
                <Textarea id="note" value={note} onChange={(e) => setNote(e.target.value)} placeholder="Required to resolve or dismiss" /></div>
            )}
          </div>
        )}
      </Dialog>
    </>
  );
}
