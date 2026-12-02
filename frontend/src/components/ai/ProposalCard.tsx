import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { CheckCircle2, ClipboardCheck, XCircle } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { Button } from "../ui/button";
import { Badge, Input } from "../ui/primitives";
import { ConfirmDialog } from "../ui/dialog";
import type { Proposal } from "./types";

/** Preview-and-confirm card. Nothing executes until an authorized human confirms; success is shown only after the backend confirms. */
export function ProposalCard({ proposal: initial }: { proposal: Proposal }) {
  const [proposal, setProposal] = useState(initial);
  const [open, setOpen] = useState(false);
  const [phrase, setPhrase] = useState("");
  const qc = useQueryClient();

  const confirm = useMutation({
    mutationFn: () => api<Proposal>(`/ai/actions/${proposal.id}/confirm`, { method: "POST", body: { confirmationPhrase: phrase || null } }),
    onSuccess: (p) => { setProposal(p); setOpen(false); toast.success("Action completed"); qc.invalidateQueries(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const reject = useMutation({
    mutationFn: () => api<Proposal>(`/ai/actions/${proposal.id}/reject`, { method: "POST" }),
    onSuccess: (p) => setProposal(p),
    onError: (e) => toast.error(errorMessage(e)),
  });

  const done = proposal.status !== "PROPOSED";
  return (
    <div className="rounded-xl border border-warning/30 bg-warning-soft/30">
      <div className="flex flex-wrap items-center gap-2 border-b border-warning/20 px-3.5 py-2">
        <Badge tone="warning"><ClipboardCheck className="h-3 w-3" /> Proposed action · needs your confirmation</Badge>
        <span className="text-[12.5px] font-medium">{proposal.title}</span>
      </div>
      <div className="space-y-2 px-3.5 py-2.5 text-[12.5px]">
        <dl className="grid gap-x-4 gap-y-1 sm:grid-cols-2">
          {Object.entries(proposal.preview).map(([k, v]) => (
            <div key={k}><dt className="text-[11px] text-muted">{k}</dt><dd className="font-medium break-words">{typeof v === "object" ? JSON.stringify(v) : String(v)}</dd></div>
          ))}
        </dl>
        <p className="text-muted">Affects {proposal.affectedCount} record(s){proposal.requiresBulkConfirmation ? " — bulk operation, extra confirmation required" : ""}.</p>
        {done ? (
          <p className="flex items-center gap-1.5 font-medium">
            {proposal.status === "EXECUTED" ? <CheckCircle2 className="h-4 w-4 text-success" /> : <XCircle className="h-4 w-4 text-muted" />}
            {proposal.status === "EXECUTED" ? "Executed and recorded in the audit log" : `Status: ${proposal.status.toLowerCase()}`}
          </p>
        ) : (
          <div className="flex gap-2 pt-1">
            <Button size="sm" onClick={() => setOpen(true)}>Review & confirm</Button>
            <Button size="sm" variant="secondary" loading={reject.isPending} onClick={() => reject.mutate()}>Discard</Button>
          </div>
        )}
      </div>
      <ConfirmDialog open={open} onOpenChange={setOpen} title="Confirm action" confirmLabel="Confirm and execute" loading={confirm.isPending}
        description="This runs through the normal application service with your permissions and is audited as AI-assisted."
        onConfirm={() => confirm.mutate()}>
        <p className="text-[13px] font-medium">{proposal.title}</p>
        {proposal.requiresBulkConfirmation && proposal.confirmationPhrase && (
          <div className="mt-3 space-y-1.5">
            <label htmlFor="phrase" className="text-[12.5px] text-muted">Type <span className="font-mono font-semibold text-fg">{proposal.confirmationPhrase}</span> to confirm this bulk operation</label>
            <Input id="phrase" value={phrase} onChange={(e) => setPhrase(e.target.value)} autoComplete="off" />
          </div>
        )}
      </ConfirmDialog>
    </div>
  );
}
