import { useEffect, useMemo, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { Plus, Sparkles, X } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { Balance, CheckView, LeaveTypeView, RequestView } from "@/lib/types";
import { fmtDate, fmtDays, newIdempotencyKey } from "@/lib/utils";
import { Dialog } from "../ui/dialog";
import { Button } from "../ui/button";
import { Field, Input, NativeSelect, Skeleton, Textarea } from "../ui/primitives";
import { ChecksList } from "./ApplyLeaveDialog";

interface PartPlan { leaveTypeId: string; code: string; name: string; color: string; days: number; startDate: string | null; endDate: string | null;
  availableBefore: number; availableAfter: number; valid: boolean; checks: { code: string; status: CheckView["status"]; message: string }[]; paid: boolean }
interface Plan { startDate: string; endDate: string; workingDays: number; plannedDays: number; suggested: boolean; valid: boolean; parts: PartPlan[]; notes: string[];
  unpaidDays: number }
interface Row { leaveTypeId: string; days: number }

/**
 * One continuous absence split across several leave types (e.g. 2 CL + 2 EL + 4 ML). The server
 * suggests a split that uses leave which would otherwise lapse; the employee can change it.
 */
export function CombinedLeaveDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (o: boolean) => void }) {
  const qc = useQueryClient();
  const types = useQuery({ queryKey: ["leave-types"], queryFn: () => api<LeaveTypeView[]>("/leave/types"), enabled: open });
  const balances = useQuery({ queryKey: ["balances", "me"], queryFn: () => api<Balance[]>("/leave/balances/me"), enabled: open });
  const [start, setStart] = useState("");
  const [end, setEnd] = useState("");
  const [rows, setRows] = useState<Row[] | null>(null); // null = let the server suggest
  const [reason, setReason] = useState("");
  const key = useRef(newIdempotencyKey());

  useEffect(() => {
    if (open) { setStart(""); setEnd(""); setRows(null); setReason(""); key.current = newIdempotencyKey(); }
  }, [open]);

  const ready = !!start && !!end && end >= start && (rows === null || rows.every((r) => r.leaveTypeId && r.days >= 1));
  const body = useMemo(() => (ready ? { startDate: start, endDate: end, parts: rows ?? undefined } : null), [ready, start, end, rows]);
  const [debounced, setDebounced] = useState(body);
  useEffect(() => { const t = setTimeout(() => setDebounced(body), 300); return () => clearTimeout(t); }, [body]);
  const plan = useQuery({
    queryKey: ["combined-preview", debounced],
    queryFn: ({ signal }) => api<Plan>("/leave/requests/combined/preview", { method: "POST", body: debounced, signal }),
    enabled: open && !!debounced,
    placeholderData: (prev) => prev,
  });

  // Show the server's suggestion as editable rows.
  const p = plan.data;
  const shown: Row[] = rows ?? p?.parts.map((x) => ({ leaveTypeId: x.leaveTypeId, days: x.days })) ?? [];
  const edit = (next: Row[]) => setRows(next);

  const submit = useMutation({
    mutationFn: () => api<RequestView[]>("/leave/requests/combined", { method: "POST", headers: { "Idempotency-Key": key.current },
      body: { startDate: start, endDate: end, parts: shown, reason: reason || null } }),
    onSuccess: (list) => {
      const days = list.reduce((n, r) => n + Number(r.chargeableDays), 0);
      toast.success(`Combined leave submitted: ${list.length} parts, ${fmtDays(days)} day(s) pending approval`);
      ["balances", "requests", "dashboard", "calendar"].forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
      onOpenChange(false);
    },
    onError: (e) => toast.error(errorMessage(e)),
  });

  const usable = (types.data ?? []).filter((t) => t.active && !t.medical && (!balances.data || balances.data.some((b) => b.leaveTypeId === t.id)));
  const isPaid = (id: string) => usable.find((t) => t.id === id)?.paid !== false;
  const available = (id: string) => balances.data?.find((b) => b.leaveTypeId === id)?.available;
  const partFor = (id: string) => p?.parts.find((x) => x.leaveTypeId === id);
  const planned = shown.reduce((n, r) => n + (Number(r.days) || 0), 0);

  return (
    <Dialog open={open} onOpenChange={onOpenChange} className="sm:max-w-2xl" title="Combine leave types"
      description="Take one continuous break and spread it over several leave types, for example 3 CL + 2 days Leave Without Pay."
      footer={<>
        <Button variant="secondary" onClick={() => onOpenChange(false)}>Cancel</Button>
        <Button loading={submit.isPending} disabled={!p?.valid || shown.length < 2 || submit.isPending} onClick={() => submit.mutate()}>Submit all parts</Button>
      </>}>
      <div className="space-y-5">
        <div className="grid grid-cols-2 gap-3">
          <Field label="From" htmlFor="cl-start"><Input id="cl-start" type="date" value={start} onChange={(e) => setStart(e.target.value)} /></Field>
          <Field label="To" htmlFor="cl-end"><Input id="cl-end" type="date" min={start || undefined} value={end} onChange={(e) => setEnd(e.target.value)} /></Field>
        </div>

        {!ready && !start && <p className="text-[13px] text-muted">Pick your dates. We will suggest how to split them so leave that would lapse at year end gets used.</p>}
        {plan.isFetching && !p && <Skeleton className="h-32" />}
        {plan.isError && <p className="text-[13px] text-danger">{errorMessage(plan.error)}</p>}

        {p && ready && (
          <>
            <div className="flex flex-wrap items-center justify-between gap-2 text-[13px]">
              <p><b>{p.workingDays}</b> working day(s) in these dates · <span className={planned === p.workingDays ? "text-success" : "text-danger"}>{planned} planned</span></p>
              {rows !== null && <Button size="sm" variant="ghost" onClick={() => setRows(null)}><Sparkles /> Suggest again</Button>}
            </div>
            <ul className="divide-y divide-border rounded-xl border border-border">
              {shown.map((r, i) => {
                const pp = partFor(r.leaveTypeId);
                const failing = pp?.checks.filter((c) => c.status !== "PASS") ?? [];
                return (
                  <li key={i} className="space-y-2 px-4 py-3">
                    <div className="flex flex-wrap items-end gap-3">
                      <Field label={`Part ${i + 1}`} htmlFor={`cl-t-${i}`} className="min-w-[180px] flex-1">
                        <NativeSelect id={`cl-t-${i}`} value={r.leaveTypeId} onChange={(e) => edit(shown.map((x, j) => (j === i ? { ...x, leaveTypeId: e.target.value } : x)))}>
                          <option value="">Select…</option>
                          {usable.map((t) => <option key={t.id} value={t.id} disabled={t.id !== r.leaveTypeId && shown.some((x) => x.leaveTypeId === t.id)}>
                            {t.name} ({t.code}){!t.paid ? " · unpaid" : available(t.id) !== undefined ? ` · ${fmtDays(available(t.id)!)} left` : ""}</option>)}
                        </NativeSelect>
                      </Field>
                      <Field label="Days" htmlFor={`cl-d-${i}`} className="w-24">
                        <Input id={`cl-d-${i}`} type="number" min={1} step={1} value={r.days}
                          onChange={(e) => edit(shown.map((x, j) => (j === i ? { ...x, days: Math.max(0, Math.floor(Number(e.target.value))) } : x)))} />
                      </Field>
                      <Button size="icon" variant="ghost" aria-label={`Remove part ${i + 1}`} disabled={shown.length <= 2} onClick={() => edit(shown.filter((_, j) => j !== i))}><X /></Button>
                    </div>
                    {pp?.startDate && (
                      <p className="text-[12.5px] text-muted">
                        <span className="mr-1.5 inline-block h-2 w-2 rounded-full align-middle" style={{ background: pp.color }} />
                        {fmtDate(pp.startDate, "EEE d MMM")}{pp.endDate !== pp.startDate && ` – ${fmtDate(pp.endDate!, "EEE d MMM")}`} · {isPaid(r.leaveTypeId)
                          ? <>{pp.code} {fmtDays(pp.availableBefore)} → {fmtDays(pp.availableAfter)} left</>
                          : <span className="font-medium text-warning">Unpaid · deducted from salary</span>}
                      </p>
                    )}
                    {failing.length > 0 && <ChecksList checks={failing} />}
                  </li>
                );
              })}
            </ul>
            {shown.length < usable.length && (
              <Button size="sm" variant="secondary" onClick={() => edit([...shown, { leaveTypeId: usable.find((t) => !shown.some((x) => x.leaveTypeId === t.id))?.id ?? "", days: 1 }])}>
                <Plus /> Add a leave type
              </Button>
            )}
            {p.unpaidDays > 0 && (
              <p className="rounded-lg border border-warning/40 bg-warning-soft px-3 py-2 text-[13px]">
                <b>{p.unpaidDays} of {p.workingDays} day(s) are unpaid.</b> Your salary for those days is deducted (loss of pay).
              </p>
            )}
            {p.notes.map((n) => <p key={n} className="text-[12.5px] text-muted">{n}</p>)}
          </>
        )}

        <Field label="Reason" htmlFor="cl-reason" hint="Optional, visible to your approver on every part.">
          <Textarea id="cl-reason" rows={2} value={reason} maxLength={1000} onChange={(e) => setReason(e.target.value)} />
        </Field>
      </div>
    </Dialog>
  );
}
