import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { motion } from "motion/react";
import { format } from "date-fns";
import { toast } from "sonner";
import { CalendarPlus, Check, Inbox, X } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { CompOffView } from "@/lib/types";
import { fadeUp, stagger } from "@/lib/motion";
import { fmtDate, fmtDays } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, EmptyState, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton, Textarea } from "@/components/ui/primitives";
import { Dialog } from "@/components/ui/dialog";
import { StatusBadge } from "@/components/StatusBadge";

const MINE = ["comp-off", "mine"] as const;
const PENDING = ["comp-off", "pending"] as const;

/** Compensatory off: claim time off for a weekend or holiday worked; managers and HR decide claims. */
export function CompOffPage() {
  const qc = useQueryClient();
  const mine = useQuery({ queryKey: MINE, queryFn: () => api<CompOffView[]>("/leave/comp-off/mine") });
  const pending = useQuery({ queryKey: PENDING, queryFn: () => api<CompOffView[]>("/leave/comp-off/pending") });
  const [claimOpen, setClaimOpen] = useState(false);
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ["comp-off"] });
    qc.invalidateQueries({ queryKey: ["balances"] });
    qc.invalidateQueries({ queryKey: ["dashboard"] });
  };
  const cancel = useMutation({
    mutationFn: (c: CompOffView) => api(`/leave/comp-off/${c.id}/cancel`, { method: "POST", body: { version: c.version } }),
    onSuccess: () => { toast.success("Claim cancelled"); refresh(); },
    onError: (e) => toast.error(errorMessage(e)),
  });

  return (
    <motion.div variants={stagger} initial="hidden" animate="show" className="space-y-5">
      <PageHeader title="Comp-off" description="Worked on a weekend or holiday? Claim the day back. Once approved it is added to your Compensatory Off balance and must be used before it expires."
        actions={<Button onClick={() => setClaimOpen(true)}><CalendarPlus /> Claim comp-off</Button>} />
      <ClaimDialog open={claimOpen} onOpenChange={setClaimOpen} onDone={refresh} />

      {(pending.data?.length ?? 0) > 0 && (
        <motion.div variants={fadeUp}>
          <Card>
            <CardHeader title="Claims to decide" description="Your team's comp-off claims. Approving credits the days to their balance." />
            <ul className="divide-y divide-border border-t border-border">
              {pending.data!.map((c) => <DecideRow key={c.id} c={c} onDone={refresh} />)}
            </ul>
          </Card>
        </motion.div>
      )}

      <motion.div variants={fadeUp}>
        <Card>
          <CardHeader title="My claims" />
          {mine.isLoading ? <Skeleton className="m-5 h-24" /> : mine.isError ? <ErrorState message={errorMessage(mine.error)} onRetry={() => mine.refetch()} /> :
            mine.data!.length === 0 ? (
              <EmptyState icon={<Inbox />} title="No comp-off claims yet" description="After you work on a weekend or holiday, claim it here within 60 days." />
            ) : (
              <ul className="divide-y divide-border border-t border-border">
                {mine.data!.map((c) => (
                  <li key={c.id} className="flex flex-wrap items-center gap-3 px-5 py-3 text-[13px]">
                    <div className="min-w-[180px] flex-1">
                      <p className="font-medium">{fmtDate(c.workDate, "EEE, d MMM yyyy")} · {fmtDays(c.days)} day</p>
                      <p className="text-[12px] text-muted">{c.dayKind} · {c.reason}</p>
                      {c.decisionComment && <p className="text-[12px] text-muted">{c.decidedBy}: {c.decisionComment}</p>}
                    </div>
                    {c.status === "APPROVED" && c.expiresOn && (
                      c.expired ? <Badge>expired {fmtDate(c.expiresOn)}</Badge> : <span className="text-[12px] text-muted">use by {fmtDate(c.expiresOn)}</span>
                    )}
                    <StatusBadge status={c.status} />
                    {c.canCancel && <Button size="sm" variant="ghost" loading={cancel.isPending && cancel.variables?.id === c.id} onClick={() => cancel.mutate(c)}>Cancel</Button>}
                  </li>
                ))}
              </ul>
            )}
        </Card>
      </motion.div>
    </motion.div>
  );
}

function ClaimDialog({ open, onOpenChange, onDone }: { open: boolean; onOpenChange: (o: boolean) => void; onDone: () => void }) {
  const today = format(new Date(), "yyyy-MM-dd");
  const [form, setForm] = useState({ workDate: "", days: "1", reason: "" });
  const claim = useMutation({
    mutationFn: () => api<CompOffView>("/leave/comp-off", { method: "POST", body: { workDate: form.workDate, days: Number(form.days), reason: form.reason } }),
    onSuccess: () => { toast.success("Comp-off claimed. Your manager has been notified."); setForm({ workDate: "", days: "1", reason: "" }); onOpenChange(false); onDone(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  return (
    <Dialog open={open} onOpenChange={onOpenChange} title="Claim comp-off" description="Only for a weekend or holiday you worked, within the last 60 days."
      footer={<Button disabled={!form.workDate || !form.reason.trim()} loading={claim.isPending} onClick={() => claim.mutate()}>Submit claim</Button>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Day worked" htmlFor="co-date"><Input id="co-date" type="date" max={today} value={form.workDate} onChange={(e) => setForm({ ...form, workDate: e.target.value })} /></Field>
        <Field label="Time worked" htmlFor="co-days">
          <NativeSelect id="co-days" value={form.days} onChange={(e) => setForm({ ...form, days: e.target.value })}>
            <option value="1">Full day (1 day off)</option><option value="0.5">Half day (0.5 day off)</option>
          </NativeSelect></Field>
        <Field label="What did you work on?" htmlFor="co-reason" className="sm:col-span-2">
          <Textarea id="co-reason" maxLength={500} value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function DecideRow({ c, onDone }: { c: CompOffView; onDone: () => void }) {
  const [comment, setComment] = useState("");
  const decide = useMutation({
    mutationFn: (action: "approve" | "reject") => api(`/leave/comp-off/${c.id}/${action}`, { method: "POST", body: { version: c.version, comment: comment || null } }),
    onSuccess: (_, action) => { toast.success(action === "approve" ? `${c.employeeName}'s comp-off approved and credited` : "Claim rejected"); onDone(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  return (
    <li className="space-y-2 px-5 py-3 text-[13px]">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-medium">{c.employeeName}</span>
        {c.departmentName && <span className="text-muted">· {c.departmentName}</span>}
        <span className="text-muted">· worked {fmtDate(c.workDate, "EEE, d MMM")} ({c.dayKind})</span>
        <Badge tone="warning" className="ml-auto">{fmtDays(c.days)} day</Badge>
      </div>
      <p className="rounded-lg bg-surface-2 px-3 py-2">{c.reason}</p>
      <div className="flex flex-wrap items-center gap-2">
        <Input aria-label={`Comment for ${c.employeeName}`} placeholder="Comment (required to reject)" className="min-w-[220px] flex-1" value={comment} onChange={(e) => setComment(e.target.value)} />
        <Button size="sm" loading={decide.isPending && decide.variables === "approve"} onClick={() => decide.mutate("approve")}><Check /> Approve</Button>
        <Button size="sm" variant="secondary" disabled={!comment.trim()} loading={decide.isPending && decide.variables === "reject"} onClick={() => decide.mutate("reject")}><X /> Reject</Button>
      </div>
    </li>
  );
}
