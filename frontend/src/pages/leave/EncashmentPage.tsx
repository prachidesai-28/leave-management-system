import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { motion } from "motion/react";
import { toast } from "sonner";
import { Banknote, Check, X } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { EncashmentOption, EncashmentRule, EncashmentView } from "@/lib/types";
import { fadeUp, stagger } from "@/lib/motion";
import { fmtDate, fmtDays } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, EmptyState, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton, Switch, Textarea } from "@/components/ui/primitives";
import { Dialog } from "@/components/ui/dialog";
import { StatusBadge } from "@/components/StatusBadge";

/** Leave encashment: convert unused days of an encashable leave type into pay. HR approves; payroll picks it up. */
export function EncashmentPage() {
  const qc = useQueryClient();
  const { can } = useAuth();
  const options = useQuery({ queryKey: ["encashment", "options"], queryFn: () => api<EncashmentOption[]>("/leave/encashment/options") });
  const mine = useQuery({ queryKey: ["encashment", "mine"], queryFn: () => api<EncashmentView[]>("/leave/encashment/mine") });
  const pending = useQuery({ queryKey: ["encashment", "pending"], queryFn: () => api<EncashmentView[]>("/leave/encashment/pending") });
  const [open, setOpen] = useState(false);
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ["encashment"] });
    qc.invalidateQueries({ queryKey: ["balances"] });
    qc.invalidateQueries({ queryKey: ["dashboard"] });
  };
  const cancel = useMutation({
    mutationFn: (e: EncashmentView) => api(`/leave/encashment/${e.id}/cancel`, { method: "POST", body: { version: e.version } }),
    onSuccess: () => { toast.success("Request cancelled"); refresh(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const opts = options.data ?? [];
  const canRequest = opts.some((o) => o.maxNow > 0);

  return (
    <motion.div variants={stagger} initial="hidden" animate="show" className="space-y-5">
      <PageHeader title="Leave encashment" description="Turn unused leave into pay. Once HR approves, the days leave your balance and are paid with payroll."
        actions={<Button disabled={!canRequest} onClick={() => setOpen(true)}><Banknote /> Encash leave</Button>} />
      <EncashDialog open={open} onOpenChange={setOpen} options={opts} onDone={refresh} />

      <motion.div variants={fadeUp}>
        {options.isLoading ? <Skeleton className="h-24" /> : options.isError ? <ErrorState message={errorMessage(options.error)} onRetry={() => options.refetch()} /> :
          opts.length === 0 ? (
            <Card><EmptyState icon={<Banknote />} title="No leave can be encashed" description="Your organization has not made any leave type encashable." /></Card>
          ) : (
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
              {opts.map((o) => (
                <Card key={o.leaveTypeId} className="space-y-2 p-4 text-[13px]">
                  <div className="flex items-center gap-2">
                    <span className="size-2.5 rounded-full" style={{ background: o.color }} aria-hidden />
                    <span className="font-medium">{o.name}</span>
                    <span className="ml-auto text-[12px] text-muted">{o.yearLabel}</span>
                  </div>
                  <p className="text-2xl font-semibold tabular-nums">{fmtDays(o.maxNow)} <span className="text-[13px] font-normal text-muted">day(s) you can encash now</span></p>
                  <p className="text-[12px] text-muted">
                    Balance {fmtDays(o.available)}
                    {o.minBalance > 0 && ` · keep at least ${fmtDays(o.minBalance)}`}
                    {o.maxDaysPerYear != null && ` · up to ${fmtDays(o.maxDaysPerYear)} a year (${fmtDays(o.encashedThisYear)} done)`}
                    {o.pending > 0 && ` · ${fmtDays(o.pending)} pending`}
                  </p>
                </Card>
              ))}
            </div>
          )}
      </motion.div>

      {(pending.data?.length ?? 0) > 0 && (
        <motion.div variants={fadeUp}>
          <Card>
            <CardHeader title="Requests to decide" description="Approving takes the days from the employee's balance and adds them to payroll." />
            <ul className="divide-y divide-border border-t border-border">
              {pending.data!.map((e) => <DecideRow key={e.id} e={e} onDone={refresh} />)}
            </ul>
          </Card>
        </motion.div>
      )}

      <motion.div variants={fadeUp}>
        <Card>
          <CardHeader title="My requests" />
          {mine.isLoading ? <Skeleton className="m-5 h-20" /> : mine.isError ? <ErrorState message={errorMessage(mine.error)} /> :
            mine.data!.length === 0 ? <p className="border-t border-border px-5 py-4 text-[13px] text-muted">No encashment requests yet.</p> : (
              <ul className="divide-y divide-border border-t border-border">
                {mine.data!.map((e) => (
                  <li key={e.id} className="flex flex-wrap items-center gap-3 px-5 py-3 text-[13px]">
                    <div className="min-w-[200px] flex-1">
                      <p className="font-medium">{fmtDays(e.days)} day(s) of {e.leaveTypeName} · {e.yearLabel}</p>
                      <p className="text-[12px] text-muted">Asked {fmtDate(e.createdAt)}{e.reason ? ` · ${e.reason}` : ""}</p>
                      {e.decisionComment && <p className="text-[12px] text-muted">{e.decidedBy}: {e.decisionComment}</p>}
                    </div>
                    <StatusBadge status={e.status} />
                    {e.canCancel && <Button size="sm" variant="ghost" loading={cancel.isPending && cancel.variables?.id === e.id} onClick={() => cancel.mutate(e)}>Cancel</Button>}
                  </li>
                ))}
              </ul>
            )}
        </Card>
      </motion.div>

      {can("leave.config.manage") && <RulesCard />}
    </motion.div>
  );
}

function EncashDialog({ open, onOpenChange, options, onDone }: { open: boolean; onOpenChange: (o: boolean) => void; options: EncashmentOption[]; onDone: () => void }) {
  const usable = options.filter((o) => o.maxNow > 0);
  const [typeId, setTypeId] = useState("");
  const [days, setDays] = useState("1");
  const [reason, setReason] = useState("");
  const selected = usable.find((o) => o.leaveTypeId === typeId) ?? usable[0];
  const n = Number(days);
  const valid = !!selected && n > 0 && n * 2 === Math.round(n * 2) && n <= selected.maxNow;
  const submit = useMutation({
    mutationFn: () => api<EncashmentView>("/leave/encashment", { method: "POST", body: { leaveTypeId: selected!.leaveTypeId, days: n, reason: reason || null } }),
    onSuccess: () => { toast.success("Encashment requested. HR has been notified."); setReason(""); setDays("1"); onOpenChange(false); onDone(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  return (
    <Dialog open={open} onOpenChange={onOpenChange} title="Encash leave" description="Days are taken from your balance only when HR approves."
      footer={<Button disabled={!valid} loading={submit.isPending} onClick={() => submit.mutate()}>Submit request</Button>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Leave type" htmlFor="en-type">
          <NativeSelect id="en-type" value={selected?.leaveTypeId ?? ""} onChange={(e) => setTypeId(e.target.value)}>
            {usable.map((o) => <option key={o.leaveTypeId} value={o.leaveTypeId}>{o.name} (up to {fmtDays(o.maxNow)})</option>)}
          </NativeSelect></Field>
        <Field label="Days" htmlFor="en-days" hint="In half days" error={selected && n > selected.maxNow ? `At most ${fmtDays(selected.maxNow)}` : undefined}>
          <Input id="en-days" type="number" min={0.5} step={0.5} max={selected?.maxNow} value={days} onChange={(e) => setDays(e.target.value)} /></Field>
        <Field label="Note (optional)" htmlFor="en-reason" className="sm:col-span-2">
          <Textarea id="en-reason" maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function DecideRow({ e, onDone }: { e: EncashmentView; onDone: () => void }) {
  const [comment, setComment] = useState("");
  const decide = useMutation({
    mutationFn: (action: "approve" | "reject") => api(`/leave/encashment/${e.id}/${action}`, { method: "POST", body: { version: e.version, comment: comment || null } }),
    onSuccess: (_, action) => { toast.success(action === "approve" ? `${e.employeeName}'s encashment approved` : "Request rejected"); onDone(); },
    onError: (err) => toast.error(errorMessage(err)),
  });
  return (
    <li className="space-y-2 px-5 py-3 text-[13px]">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-medium">{e.employeeName}</span>
        {e.departmentName && <span className="text-muted">· {e.departmentName}</span>}
        <span className="text-muted">· {e.leaveTypeName} · {e.yearLabel}</span>
        <Badge tone="warning" className="ml-auto">{fmtDays(e.days)} day(s)</Badge>
      </div>
      {e.reason && <p className="rounded-lg bg-surface-2 px-3 py-2">{e.reason}</p>}
      <div className="flex flex-wrap items-center gap-2">
        <Input aria-label={`Comment for ${e.employeeName}`} placeholder="Comment (required to reject)" className="min-w-[220px] flex-1" value={comment} onChange={(ev) => setComment(ev.target.value)} />
        <Button size="sm" loading={decide.isPending && decide.variables === "approve"} onClick={() => decide.mutate("approve")}><Check /> Approve</Button>
        <Button size="sm" variant="secondary" disabled={!comment.trim()} loading={decide.isPending && decide.variables === "reject"} onClick={() => decide.mutate("reject")}><X /> Reject</Button>
      </div>
    </li>
  );
}

function RulesCard() {
  const rules = useQuery({ queryKey: ["encashment", "rules"], queryFn: () => api<EncashmentRule[]>("/leave/encashment/rules") });
  return (
    <motion.div variants={fadeUp}>
      <Card>
        <CardHeader title="Encashment rules (HR)" description="Choose which paid leave types can be encashed, a yearly limit per employee, and how many days must stay in the balance." />
        {rules.isLoading ? <Skeleton className="m-5 h-20" /> : rules.isError ? <ErrorState message={errorMessage(rules.error)} /> : (
          <ul className="divide-y divide-border border-t border-border">
            {rules.data!.filter((r) => r.active).map((r) => <RuleRow key={r.leaveTypeId} rule={r} />)}
          </ul>
        )}
      </Card>
    </motion.div>
  );
}

function RuleRow({ rule }: { rule: EncashmentRule }) {
  const qc = useQueryClient();
  const [on, setOn] = useState(rule.encashable);
  const [max, setMax] = useState(rule.maxDaysPerYear == null ? "" : String(rule.maxDaysPerYear));
  const [min, setMin] = useState(String(rule.minBalance));
  const save = useMutation({
    mutationFn: () => api<EncashmentRule>(`/leave/encashment/rules/${rule.leaveTypeId}`, { method: "PUT",
      body: { encashable: on, maxDaysPerYear: max === "" ? null : Number(max), minBalance: min === "" ? 0 : Number(min) } }),
    onSuccess: () => { toast.success(`${rule.name} saved`); qc.invalidateQueries({ queryKey: ["encashment"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const dirty = on !== rule.encashable || max !== (rule.maxDaysPerYear == null ? "" : String(rule.maxDaysPerYear)) || min !== String(rule.minBalance);
  return (
    <li className="flex flex-wrap items-center gap-3 px-5 py-3 text-[13px]">
      <div className="min-w-[160px] flex-1">
        <p className="font-medium">{rule.name} <span className="text-muted">({rule.code})</span></p>
        {!rule.paid && <p className="text-[12px] text-muted">Unpaid: cannot be encashed</p>}
      </div>
      <label className="flex items-center gap-2 text-[12px]">
        <Switch checked={on} disabled={!rule.paid} onCheckedChange={setOn} aria-label={`${rule.name} encashable`} /> Encashable
      </label>
      <Input aria-label={`${rule.name} yearly limit`} type="number" min={0.5} step={0.5} placeholder="No yearly limit" className="w-36" disabled={!on} value={max} onChange={(e) => setMax(e.target.value)} />
      <Input aria-label={`${rule.name} days to keep`} type="number" min={0} step={0.5} placeholder="Keep 0" className="w-24" disabled={!on} value={min} onChange={(e) => setMin(e.target.value)} />
      <Button size="sm" variant="secondary" disabled={!dirty} loading={save.isPending} onClick={() => save.mutate()}>Save</Button>
    </li>
  );
}
