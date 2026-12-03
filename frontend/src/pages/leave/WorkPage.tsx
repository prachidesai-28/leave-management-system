import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { motion } from "motion/react";
import { addDays, endOfMonth, format, startOfMonth } from "date-fns";
import { toast } from "sonner";
import { Briefcase, Check, House, Inbox, X } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { WorkKind, WorkPolicy, WorkView } from "@/lib/types";
import { fadeUp, stagger } from "@/lib/motion";
import { fmtDays, fmtRange } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, EmptyState, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton, Textarea } from "@/components/ui/primitives";
import { Dialog } from "@/components/ui/dialog";
import { StatusBadge } from "@/components/StatusBadge";

const KIND_LABEL: Record<WorkKind, string> = { WFH: "Work from home", ON_DUTY: "On duty" };

/** Work from home and on-duty requests: not leave, so no balance is used. The manager approves. */
export function WorkPage() {
  const qc = useQueryClient();
  const { can } = useAuth();
  const mine = useQuery({ queryKey: ["work", "mine"], queryFn: () => api<WorkView[]>("/leave/work/mine") });
  const pending = useQuery({ queryKey: ["work", "pending"], queryFn: () => api<WorkView[]>("/leave/work/pending") });
  const policy = useQuery({ queryKey: ["work", "policy"], queryFn: () => api<WorkPolicy>("/leave/work/policy") });
  const showTeam = can("leave.team.read", "leave.org.read");
  const [open, setOpen] = useState<WorkKind | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ["work"] });
  const cancel = useMutation({
    mutationFn: (w: WorkView) => api(`/leave/work/${w.id}/cancel`, { method: "POST", body: { version: w.version } }),
    onSuccess: () => { toast.success("Request cancelled"); refresh(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const p = policy.data;

  return (
    <motion.div variants={stagger} initial="hidden" animate="show" className="space-y-5">
      <PageHeader title="WFH & on duty"
        description="Ask to work from home, or record official work away from the office (client visit, training, travel). These are not leave: no balance is used."
        actions={<>
          <Button variant="secondary" onClick={() => setOpen("ON_DUTY")}><Briefcase /> On duty</Button>
          <Button onClick={() => setOpen("WFH")}><House /> Work from home</Button>
        </>} />
      <RequestDialog kind={open} onClose={() => setOpen(null)} onDone={refresh} policy={p} />

      {p && (
        <motion.div variants={fadeUp}>
          <Card className="flex flex-wrap items-center gap-3 px-5 py-3 text-[13px]">
            <House className="size-4 text-muted" aria-hidden />
            {p.wfhDaysPerMonth == null
              ? <span>No monthly limit on work from home. You have {fmtDays(p.wfhUsedThisMonth)} WFH day(s) this month.</span>
              : <span>You have used <b>{fmtDays(p.wfhUsedThisMonth)}</b> of <b>{p.wfhDaysPerMonth}</b> WFH days this month.</span>}
            {can("leave.config.manage") && <PolicyEditor policy={p} />}
          </Card>
        </motion.div>
      )}

      {(pending.data?.length ?? 0) > 0 && (
        <motion.div variants={fadeUp}>
          <Card>
            <CardHeader title="Requests to decide" description="Your team's WFH and on-duty requests." />
            <ul className="divide-y divide-border border-t border-border">
              {pending.data!.map((w) => <DecideRow key={w.id} w={w} onDone={refresh} />)}
            </ul>
          </Card>
        </motion.div>
      )}

      {showTeam && <TeamCard />}

      <motion.div variants={fadeUp}>
        <Card>
          <CardHeader title="My requests" />
          {mine.isLoading ? <Skeleton className="m-5 h-24" /> : mine.isError ? <ErrorState message={errorMessage(mine.error)} onRetry={() => mine.refetch()} /> :
            mine.data!.length === 0 ? (
              <EmptyState icon={<Inbox />} title="No requests yet" description="Ask for work from home or record an on-duty day with the buttons above." />
            ) : (
              <ul className="divide-y divide-border border-t border-border">
                {mine.data!.map((w) => (
                  <li key={w.id} className="flex flex-wrap items-center gap-3 px-5 py-3 text-[13px]">
                    <div className="min-w-[200px] flex-1">
                      <p className="font-medium">{KIND_LABEL[w.kind]} · {fmtRange(w.startDate, w.endDate)} · {fmtDays(w.days)} working day(s)</p>
                      <p className="text-[12px] text-muted">{w.place ? `${w.place} · ` : ""}{w.reason}</p>
                      {w.decisionComment && <p className="text-[12px] text-muted">{w.decidedBy}: {w.decisionComment}</p>}
                    </div>
                    <StatusBadge status={w.status} />
                    {w.canCancel && <Button size="sm" variant="ghost" loading={cancel.isPending && cancel.variables?.id === w.id} onClick={() => cancel.mutate(w)}>Cancel</Button>}
                  </li>
                ))}
              </ul>
            )}
        </Card>
      </motion.div>
    </motion.div>
  );
}

function RequestDialog({ kind, onClose, onDone, policy }: { kind: WorkKind | null; onClose: () => void; onDone: () => void; policy?: WorkPolicy }) {
  const empty = { startDate: "", endDate: "", place: "", reason: "" };
  const [form, setForm] = useState(empty);
  const create = useMutation({
    mutationFn: () => api<WorkView>("/leave/work", { method: "POST", body: { kind, ...form, endDate: form.endDate || form.startDate, place: form.place || null } }),
    onSuccess: (w) => { toast.success(`${KIND_LABEL[w.kind]} requested for ${fmtDays(w.days)} working day(s). Your manager has been notified.`); setForm(empty); onClose(); onDone(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const onDuty = kind === "ON_DUTY";
  const ready = !!form.startDate && !!form.reason.trim() && (!onDuty || !!form.place.trim());
  return (
    <Dialog open={kind != null} onOpenChange={(o) => !o && onClose()} title={onDuty ? "Record on duty" : "Ask to work from home"}
      description={onDuty ? "Official work away from the office. You are not on leave." : policy?.wfhDaysPerMonth != null
        ? `Limit: ${policy.wfhDaysPerMonth} working days a month. Weekends and holidays are not counted.` : "Weekends and holidays are not counted."}
      footer={<Button disabled={!ready} loading={create.isPending} onClick={() => create.mutate()}>Submit request</Button>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="From" htmlFor="w-from"><Input id="w-from" type="date" value={form.startDate}
          onChange={(e) => setForm({ ...form, startDate: e.target.value, endDate: form.endDate && form.endDate < e.target.value ? e.target.value : form.endDate })} /></Field>
        <Field label="To" htmlFor="w-to" hint="Leave empty for one day"><Input id="w-to" type="date" min={form.startDate} value={form.endDate} onChange={(e) => setForm({ ...form, endDate: e.target.value })} /></Field>
        {onDuty && <Field label="Where" htmlFor="w-place" className="sm:col-span-2"><Input id="w-place" maxLength={120} placeholder="Client office, city" value={form.place} onChange={(e) => setForm({ ...form, place: e.target.value })} /></Field>}
        <Field label={onDuty ? "Purpose" : "What will you work on?"} htmlFor="w-reason" className="sm:col-span-2">
          <Textarea id="w-reason" maxLength={500} value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function PolicyEditor({ policy }: { policy: WorkPolicy }) {
  const qc = useQueryClient();
  const [value, setValue] = useState(policy.wfhDaysPerMonth == null ? "" : String(policy.wfhDaysPerMonth));
  const save = useMutation({
    mutationFn: () => api<WorkPolicy>("/leave/work/policy", { method: "PUT", body: { wfhDaysPerMonth: value === "" ? null : Number(value) } }),
    onSuccess: () => { toast.success("WFH limit saved"); qc.invalidateQueries({ queryKey: ["work", "policy"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  return (
    <div className="ml-auto flex items-center gap-2">
      <label htmlFor="wfh-limit" className="text-[12px] text-muted">Monthly WFH limit (HR)</label>
      <Input id="wfh-limit" type="number" min={0} max={31} placeholder="No limit" className="w-24" value={value} onChange={(e) => setValue(e.target.value)} />
      <Button size="sm" variant="secondary" loading={save.isPending} onClick={() => save.mutate()}>Save</Button>
    </div>
  );
}

function TeamCard() {
  const [range, setRange] = useState<"week" | "month">("week");
  const today = new Date();
  const from = range === "week" ? today : startOfMonth(today);
  const to = range === "week" ? addDays(today, 6) : endOfMonth(today);
  const f = format(from, "yyyy-MM-dd");
  const t = format(to, "yyyy-MM-dd");
  const team = useQuery({ queryKey: ["work", "team", f, t], queryFn: () => api<WorkView[]>(`/leave/work/team?from=${f}&to=${t}`) });
  return (
    <motion.div variants={fadeUp}>
      <Card>
        <CardHeader title="Who is working remotely" description="Approved WFH and on-duty days for the people you can see."
          action={<NativeSelect aria-label="Period" value={range} onChange={(e) => setRange(e.target.value as "week" | "month")} className="w-36">
            <option value="week">Next 7 days</option><option value="month">This month</option></NativeSelect>} />
        {team.isLoading ? <Skeleton className="m-5 h-16" /> : team.isError ? <ErrorState message={errorMessage(team.error)} /> :
          team.data!.length === 0 ? <p className="border-t border-border px-5 py-4 text-[13px] text-muted">Everyone is in the office.</p> : (
            <ul className="divide-y divide-border border-t border-border">
              {team.data!.map((w) => (
                <li key={w.id} className="flex flex-wrap items-center gap-2 px-5 py-2.5 text-[13px]">
                  <span className="font-medium">{w.employeeName}</span>
                  <Badge tone={w.kind === "WFH" ? "primary" : "warning"}>{KIND_LABEL[w.kind]}</Badge>
                  <span className="text-muted">{fmtRange(w.startDate, w.endDate)}{w.place ? ` · ${w.place}` : ""}</span>
                </li>
              ))}
            </ul>
          )}
      </Card>
    </motion.div>
  );
}

function DecideRow({ w, onDone }: { w: WorkView; onDone: () => void }) {
  const [comment, setComment] = useState("");
  const decide = useMutation({
    mutationFn: (action: "approve" | "reject") => api(`/leave/work/${w.id}/${action}`, { method: "POST", body: { version: w.version, comment: comment || null } }),
    onSuccess: (_, action) => { toast.success(action === "approve" ? `${w.employeeName}'s request approved` : "Request rejected"); onDone(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  return (
    <li className="space-y-2 px-5 py-3 text-[13px]">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-medium">{w.employeeName}</span>
        {w.departmentName && <span className="text-muted">· {w.departmentName}</span>}
        <span className="text-muted">· {fmtRange(w.startDate, w.endDate)}{w.place ? ` · ${w.place}` : ""}</span>
        <Badge tone={w.kind === "WFH" ? "primary" : "warning"} className="ml-auto">{KIND_LABEL[w.kind]} · {fmtDays(w.days)} day(s)</Badge>
      </div>
      <p className="rounded-lg bg-surface-2 px-3 py-2">{w.reason}</p>
      <div className="flex flex-wrap items-center gap-2">
        <Input aria-label={`Comment for ${w.employeeName}`} placeholder="Comment (required to reject)" className="min-w-[220px] flex-1" value={comment} onChange={(e) => setComment(e.target.value)} />
        <Button size="sm" loading={decide.isPending && decide.variables === "approve"} onClick={() => decide.mutate("approve")}><Check /> Approve</Button>
        <Button size="sm" variant="secondary" disabled={!comment.trim()} loading={decide.isPending && decide.variables === "reject"} onClick={() => decide.mutate("reject")}><X /> Reject</Button>
      </div>
    </li>
  );
}
