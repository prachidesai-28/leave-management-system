import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { format } from "date-fns";
import { Check, Plus, Trash2, UserRoundCheck, X } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { ApproverStatus, ApprovalChain, ApproverKind, RequestView } from "@/lib/types";
import { cn, fmtDate } from "@/lib/utils";
import { Button } from "../ui/button";
import { Dialog } from "../ui/dialog";
import { Badge, Card, CardHeader, Field, Input, NativeSelect, Skeleton } from "../ui/primitives";

export const approverStatusKey = ["approvals", "me"] as const;

/** Whether the signed-in user approves for anyone, how many requests wait for them, and their delegations. */
export function useApproverStatus(enabled = true) {
  return useQuery({ queryKey: approverStatusKey, queryFn: () => api<ApproverStatus>("/leave/approvals/me"), enabled, staleTime: 30_000 });
}

/** The request's approval steps: done, current (waiting) and still to come. */
export function ApprovalProgress({ r, className }: { r: RequestView; className?: string }) {
  if (!r.approvalSteps?.length) return null;
  const finished = r.status === "APPROVED";
  const stopped = r.status === "REJECTED" || r.status === "CANCELLED";
  return (
    <ol className={cn("flex flex-wrap items-center gap-1.5 text-[12px]", className)} aria-label="Approval steps">
      {r.approvalSteps.map((s, i) => {
        const n = i + 1;
        const done = finished || n < r.approvalStep;
        const current = !finished && !stopped && n === r.approvalStep && r.status === "PENDING";
        return (
          <li key={s.approver} className="flex items-center gap-1.5">
            {i > 0 && <span className="h-px w-3 bg-border" aria-hidden />}
            <span className={cn("inline-flex items-center gap-1 rounded-full border px-2 py-0.5",
              done ? "border-transparent bg-success-soft text-success" : current ? "border-warning/50 bg-warning-soft text-warning" : "border-border text-subtle")}>
              {done ? <Check className="h-3 w-3" /> : <span className="font-semibold">{n}</span>}
              {s.label}{current && " · waiting"}
            </span>
          </li>
        );
      })}
    </ol>
  );
}

/** Out-of-office: hand approvals to a colleague for a date range, and see who handed theirs to you. */
export function DelegationDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (o: boolean) => void }) {
  const qc = useQueryClient();
  const { user } = useAuth();
  const status = useApproverStatus(open);
  const candidates = useQuery({ queryKey: ["delegate-candidates"], queryFn: () => api<{ userId: string; name: string }[]>("/leave/approvals/delegate-candidates"), enabled: open });
  const today = format(new Date(), "yyyy-MM-dd");
  const [form, setForm] = useState({ delegateUserId: "", startDate: today, endDate: "" });
  const create = useMutation({
    mutationFn: () => api("/leave/approvals/delegations", { method: "POST", body: form }),
    onSuccess: () => { toast.success("Delegation saved. Your colleague now sees your approvals for those dates."); setForm({ delegateUserId: "", startDate: today, endDate: "" }); qc.invalidateQueries({ queryKey: approverStatusKey }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const revoke = useMutation({
    mutationFn: (id: string) => api(`/leave/approvals/delegations/${id}`, { method: "DELETE" }),
    onSuccess: () => { toast.success("Delegation revoked"); qc.invalidateQueries({ queryKey: approverStatusKey }); qc.invalidateQueries({ queryKey: ["requests"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const given = status.data?.delegations ?? [];
  return (
    <Dialog open={open} onOpenChange={onOpenChange} title="Out of office" description="A colleague decides your approvals while you are away. Every decision still shows who made it."
      footer={<Button loading={create.isPending} disabled={!form.delegateUserId || !form.startDate || !form.endDate} onClick={() => create.mutate()}><UserRoundCheck /> Delegate approvals</Button>}>
      <div className="space-y-5">
        <div className="grid gap-3 sm:grid-cols-3">
          <Field label="Colleague" htmlFor="dg-user" className="sm:col-span-3">
            <NativeSelect id="dg-user" value={form.delegateUserId} onChange={(e) => setForm({ ...form, delegateUserId: e.target.value })}>
              <option value="">Select…</option>
              {candidates.data?.map((c) => <option key={c.userId} value={c.userId}>{c.name}</option>)}
            </NativeSelect>
          </Field>
          <Field label="From" htmlFor="dg-from"><Input id="dg-from" type="date" value={form.startDate} onChange={(e) => setForm({ ...form, startDate: e.target.value })} /></Field>
          <Field label="To" htmlFor="dg-to"><Input id="dg-to" type="date" min={form.startDate} value={form.endDate} onChange={(e) => setForm({ ...form, endDate: e.target.value })} /></Field>
        </div>
        {status.isLoading ? <Skeleton className="h-16" /> : given.length > 0 && (
          <ul className="divide-y divide-border rounded-xl border border-border">
            {given.map((d) => {
              const mine = d.delegatorUserId === user?.id;
              return (
                <li key={d.id} className="flex items-center gap-3 px-4 py-2.5 text-[13px]">
                  <div className="flex-1">
                    {mine ? <>You → <b>{d.delegateName}</b></> : <><b>{d.delegatorName}</b> → you</>}
                    <p className="text-[12px] text-muted">{fmtDate(d.startDate)} – {fmtDate(d.endDate)}</p>
                  </div>
                  {d.activeToday ? <Badge tone="success">active</Badge> : <Badge>upcoming</Badge>}
                  {mine && <Button size="icon" variant="ghost" aria-label="Revoke delegation" onClick={() => revoke.mutate(d.id)}><Trash2 /></Button>}
                </li>
              );
            })}
          </ul>
        )}
      </div>
    </Dialog>
  );
}

const KINDS: { value: ApproverKind; label: string; hint: string }[] = [
  { value: "REPORTING_MANAGER", label: "Reporting manager", hint: "The person the employee reports to (skipped if none)" },
  { value: "DEPARTMENT_HR", label: "Department HR", hint: "HR of the employee's department; a Super Admin for HR staff" },
  { value: "SUPER_ADMIN", label: "Super Admin", hint: "Any Super Admin" },
];

/** Leave setup: who approves, in which order, and for which request lengths. */
export function ApprovalChainCard() {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ["approval-chain"], queryFn: () => api<ApprovalChain>("/leave/config/approval-chain") });
  const [rows, setRows] = useState<{ approver: ApproverKind; minDays: string }[] | null>(null);
  const shown = rows ?? q.data?.steps.map((s) => ({ approver: s.approver, minDays: s.minDays == null ? "" : String(s.minDays) })) ?? [];
  const save = useMutation({
    mutationFn: () => api<ApprovalChain>("/leave/config/approval-chain", { method: "PUT",
      body: { steps: shown.map((r) => ({ approver: r.approver, minDays: r.minDays === "" ? null : Number(r.minDays) })) } }),
    onSuccess: () => { toast.success("Approval chain saved. New requests follow it; waiting requests keep their chain."); setRows(null); qc.invalidateQueries({ queryKey: ["approval-chain"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const edit = (i: number, patch: Partial<{ approver: ApproverKind; minDays: string }>) => setRows(shown.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const unused = KINDS.filter((k) => !shown.some((r) => r.approver === k.value));
  return (
    <Card>
      <CardHeader title="Approval chain" description="Requests pass these steps in order. A step with minimum days applies only to requests at least that long. Steps without an approver (no manager) are skipped."
        action={<Button size="sm" disabled={rows === null} loading={save.isPending} onClick={() => save.mutate()}>Save chain</Button>} />
      {q.isLoading ? <Skeleton className="m-5 h-24" /> : (
        <div className="space-y-3 border-t border-border px-5 py-4">
          {!q.data?.configured && rows === null && <p className="text-[12.5px] text-muted">Default: department HR approves every request.</p>}
          <ol className="space-y-2">
            {shown.map((r, i) => (
              <li key={i} className="flex flex-wrap items-end gap-3 rounded-lg border border-border px-3 py-2.5">
                <span className="grid h-6 w-6 place-items-center rounded-full bg-surface-2 text-[12px] font-semibold">{i + 1}</span>
                <Field label="Approver" htmlFor={`ac-a-${i}`} className="min-w-[200px] flex-1" hint={KINDS.find((k) => k.value === r.approver)?.hint}>
                  <NativeSelect id={`ac-a-${i}`} value={r.approver} onChange={(e) => edit(i, { approver: e.target.value as ApproverKind })}>
                    {KINDS.filter((k) => k.value === r.approver || !shown.some((x) => x.approver === k.value)).map((k) => <option key={k.value} value={k.value}>{k.label}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Only from (days)" htmlFor={`ac-d-${i}`} className="w-36" hint="Empty = every request">
                  <Input id={`ac-d-${i}`} type="number" min={0.5} step={0.5} value={r.minDays} onChange={(e) => edit(i, { minDays: e.target.value })} />
                </Field>
                <Button size="icon" variant="ghost" aria-label={`Remove step ${i + 1}`} disabled={shown.length <= 1} onClick={() => setRows(shown.filter((_, j) => j !== i))}><X /></Button>
              </li>
            ))}
          </ol>
          {unused.length > 0 && (
            <Button size="sm" variant="secondary" onClick={() => setRows([...shown, { approver: unused[0]!.value, minDays: "" }])}><Plus /> Add step</Button>
          )}
        </div>
      )}
    </Card>
  );
}
