import { useEffect, useMemo, useRef, useState } from "react";
import { useForm, useWatch } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, motion } from "motion/react";
import { toast } from "sonner";
import { AlertTriangle, CheckCircle2, Info, XCircle } from "lucide-react";
import { api, ApiError, errorMessage } from "@/lib/api";
import type { Balance, CheckView, EvaluationView, LeaveTypeView, RequestView } from "@/lib/types";
import { cn, fmtDays, newIdempotencyKey } from "@/lib/utils";
import { Dialog } from "../ui/dialog";
import { Button } from "../ui/button";
import { Field, Input, NativeSelect, Skeleton, Textarea } from "../ui/primitives";

const schema = z.object({
  leaveTypeId: z.string().min(1, "Choose a leave type"),
  startDate: z.string().min(1, "Choose a start date"),
  endDate: z.string().min(1, "Choose an end date"),
  dayMode: z.enum(["FULL", "FIRST_HALF", "SECOND_HALF", "HOURS", "CUSTOM"]),
  hours: z.string().optional(),
  startPortion: z.enum(["FULL", "SECOND_HALF"]),
  endPortion: z.enum(["FULL", "FIRST_HALF"]),
  reason: z.string().max(1000, "Keep the reason under 1000 characters").optional(),
}).refine((v) => !v.startDate || !v.endDate || v.endDate >= v.startDate, { path: ["endDate"], message: "End date cannot be before start date" });

type FormValues = z.infer<typeof schema>;

/** Hours for hourly (short) leave on one day, else null. */
function hoursOf(v: FormValues): number | null {
  return v.startDate === v.endDate && v.dayMode === "HOURS" && v.hours ? Number(v.hours) : null;
}

function portions(v: FormValues) {
  if (v.startDate === v.endDate) {
    const p = v.dayMode === "CUSTOM" || v.dayMode === "HOURS" ? "FULL" : v.dayMode;
    return { startPortion: p, endPortion: p };
  }
  return { startPortion: v.startPortion, endPortion: v.endPortion };
}

const checkIcon = { PASS: CheckCircle2, WARN: AlertTriangle, FAIL: XCircle };
const checkTone = { PASS: "text-success", WARN: "text-warning", FAIL: "text-danger" };

export function ChecksList({ checks }: { checks: CheckView[] }) {
  return (
    <ul className="space-y-1.5">
      {checks.map((c, i) => {
        const I = checkIcon[c.status];
        return (
          <li key={c.code + i} className="flex gap-2 text-[12.5px]">
            <I className={cn("mt-0.5 h-3.5 w-3.5 shrink-0", checkTone[c.status])} aria-label={c.status} />
            <span className={c.status === "FAIL" ? "text-fg" : "text-muted"}>{c.message}</span>
          </li>
        );
      })}
    </ul>
  );
}

export function ApplyLeaveDialog({ open, onOpenChange, defaultTypeId }: { open: boolean; onOpenChange: (o: boolean) => void; defaultTypeId?: string }) {
  const qc = useQueryClient();
  const types = useQuery({ queryKey: ["leave-types"], queryFn: () => api<LeaveTypeView[]>("/leave/types") });
  const balances = useQuery({ queryKey: ["balances", "me"], queryFn: () => api<Balance[]>("/leave/balances/me"), enabled: open });
  const idempotencyKey = useRef(newIdempotencyKey());
  const [serverChecks, setServerChecks] = useState<CheckView[] | null>(null);

  const { register, handleSubmit, control, reset, formState: { errors, isDirty } } = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { leaveTypeId: defaultTypeId ?? "", startDate: "", endDate: "", dayMode: "FULL", hours: "2", startPortion: "FULL", endPortion: "FULL", reason: "" },
  });
  const values = useWatch({ control }) as FormValues;

  useEffect(() => {
    if (open) {
      idempotencyKey.current = newIdempotencyKey();
      setServerChecks(null);
      reset({ leaveTypeId: defaultTypeId ?? "", startDate: "", endDate: "", dayMode: "FULL", hours: "2", startPortion: "FULL", endPortion: "FULL", reason: "" });
    }
  }, [open, defaultTypeId, reset]);

  const ready = !!values.leaveTypeId && !!values.startDate && !!values.endDate && values.endDate >= values.startDate;
  const previewBody = useMemo(() => ready ? { leaveTypeId: values.leaveTypeId, startDate: values.startDate, endDate: values.endDate, ...portions(values), hours: hoursOf(values) } : null,
    [ready, values.leaveTypeId, values.startDate, values.endDate, values.dayMode, values.hours, values.startPortion, values.endPortion]); // eslint-disable-line
  const [debounced, setDebounced] = useState(previewBody);
  useEffect(() => { const t = setTimeout(() => setDebounced(previewBody), 250); return () => clearTimeout(t); }, [previewBody]);

  const preview = useQuery({
    queryKey: ["leave-preview", debounced],
    queryFn: ({ signal }) => api<EvaluationView>("/leave/requests/preview", { method: "POST", body: debounced, signal }),
    enabled: open && !!debounced,
    placeholderData: (prev) => prev,
  });

  const submit = useMutation({
    mutationFn: ({ v, draft }: { v: FormValues; draft: boolean }) => api<RequestView>(`/leave/requests${draft ? "?draft=true" : ""}`, {
      method: "POST",
      headers: draft ? {} : { "Idempotency-Key": idempotencyKey.current },
      body: { leaveTypeId: v.leaveTypeId, startDate: v.startDate, endDate: v.endDate, ...portions(v), hours: hoursOf(v), reason: v.reason || null },
    }),
    onSuccess: (r, { draft }) => {
      toast.success(draft ? "Draft saved" : `Request submitted — ${fmtDays(r.chargeableDays)} day(s) pending approval`);
      qc.invalidateQueries({ queryKey: ["balances"] });
      qc.invalidateQueries({ queryKey: ["requests"] });
      qc.invalidateQueries({ queryKey: ["dashboard"] });
      qc.invalidateQueries({ queryKey: ["calendar"] });
      onOpenChange(false);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "POLICY_VALIDATION_FAILED") {
        setServerChecks((e.body.details?.checks as CheckView[]) ?? null);
        toast.error(e.message);
      } else toast.error(errorMessage(e));
    },
  });

  const close = (o: boolean) => {
    if (!o && isDirty && !submit.isPending && !window.confirm("Discard this leave request? Your changes will be lost.")) return;
    onOpenChange(o);
  };

  const selectedType = types.data?.find((t) => t.id === values.leaveTypeId);
  const balance = balances.data?.find((b) => b.leaveTypeId === values.leaveTypeId);
  const singleDay = values.startDate && values.startDate === values.endDate;
  const ev = preview.data;
  const checks = serverChecks ?? ev?.checks ?? [];

  return (
    <Dialog open={open} onOpenChange={close} title="Apply for leave" description="Chargeable days, balance and policy checks update as you type." className="sm:max-w-2xl"
      footer={<>
        <Button variant="ghost" onClick={handleSubmit((v) => submit.mutate({ v, draft: true }))} disabled={submit.isPending}>Save draft</Button>
        <Button onClick={handleSubmit((v) => submit.mutate({ v, draft: false }))} loading={submit.isPending && !submit.variables?.draft}
          disabled={submit.isPending || (ev ? !ev.valid : false)}>Submit request</Button>
      </>}>
      <form className="grid gap-5 sm:grid-cols-[1fr_240px]" onSubmit={(e) => e.preventDefault()} noValidate>
        <div className="space-y-4">
          <Field label="Leave type" htmlFor="leaveTypeId" error={errors.leaveTypeId?.message}>
            <NativeSelect id="leaveTypeId" aria-invalid={!!errors.leaveTypeId} {...register("leaveTypeId")}>
              <option value="">Select…</option>
              {types.data?.filter((t) => !balances.data || balances.data.some((b) => b.leaveTypeId === t.id))
                .map((t) => <option key={t.id} value={t.id}>{t.name} ({t.code}){t.paid ? "" : " · unpaid"}</option>)}
            </NativeSelect>
          </Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="From" htmlFor="startDate" error={errors.startDate?.message}>
              <Input id="startDate" type="date" aria-invalid={!!errors.startDate} {...register("startDate")} />
            </Field>
            <Field label="To" htmlFor="endDate" error={errors.endDate?.message}>
              <Input id="endDate" type="date" min={values.startDate || undefined} aria-invalid={!!errors.endDate} {...register("endDate")} />
            </Field>
          </div>
          {(selectedType?.allowHalfDay !== false || (singleDay && selectedType?.allowHourly)) && values.startDate && values.endDate && (
            singleDay ? (
              <fieldset>
                <legend className="mb-1.5 text-[13px] font-medium">Duration</legend>
                <div className={cn("grid gap-2", selectedType?.allowHourly ? "grid-cols-4" : "grid-cols-3")}>
                  {(["FULL", "FIRST_HALF", "SECOND_HALF", "HOURS"] as const)
                    .filter((m) => m === "FULL" || (m === "HOURS" ? !!selectedType?.allowHourly : selectedType?.allowHalfDay !== false)).map((m) => (
                    <label key={m} className={cn("cursor-pointer rounded-lg border px-3 py-2 text-center text-[12.5px] transition-colors",
                      values.dayMode === m ? "border-primary bg-primary-soft text-primary" : "border-border hover:bg-surface-2")}>
                      <input type="radio" value={m} className="sr-only" {...register("dayMode")} />
                      {m === "FULL" ? "Full day" : m === "FIRST_HALF" ? "First half" : m === "SECOND_HALF" ? "Second half" : "By the hour"}
                    </label>
                  ))}
                </div>
                {values.dayMode === "HOURS" && (
                  <Field label="Hours" htmlFor="hours" className="mt-3 w-40" hint="In steps of 0.5">
                    <Input id="hours" type="number" min={0.5} step={0.5} {...register("hours")} />
                  </Field>
                )}
              </fieldset>
            ) : (
              <div className="grid grid-cols-2 gap-3">
                <Field label="First day" htmlFor="startPortion">
                  <NativeSelect id="startPortion" {...register("startPortion")}><option value="FULL">Full day</option><option value="SECOND_HALF">Second half only</option></NativeSelect>
                </Field>
                <Field label="Last day" htmlFor="endPortion">
                  <NativeSelect id="endPortion" {...register("endPortion")}><option value="FULL">Full day</option><option value="FIRST_HALF">First half only</option></NativeSelect>
                </Field>
              </div>
            )
          )}
          <Field label="Reason" htmlFor="reason" error={errors.reason?.message}
            hint={selectedType?.medical ? "Medical details are visible only to you and authorized HR staff." : "Optional, visible to your approver."}>
            <Textarea id="reason" rows={3} {...register("reason")} />
          </Field>
        </div>

        <aside className="space-y-3 rounded-xl border border-border bg-surface-2/60 p-4" aria-live="polite">
          <div>
            <p className="text-[12px] text-muted">Chargeable days</p>
            {preview.isFetching && !ev ? <Skeleton className="mt-1 h-8 w-16" /> : (
              <motion.p key={String(ev?.chargeableDays)} initial={{ opacity: 0.4, y: 3 }} animate={{ opacity: 1, y: 0 }} className="text-3xl font-semibold tabular-nums tracking-tight">
                {ev ? fmtDays(ev.chargeableDays) : "—"}
              </motion.p>
            )}
            {ev && ev.nonWorkingDaysExcluded > 0 && <p className="text-[12px] text-muted">{ev.nonWorkingDaysExcluded} weekend/holiday day(s) not charged</p>}
          </div>
          {balance && !balance.paid && (
            <div className="border-t border-border pt-3">
              <p className="text-[12px] text-muted">{balance.leaveTypeCode} is unpaid</p>
              <p className="text-[13px] font-medium text-warning">These days are deducted from salary.</p>
              <p className="text-[11px] text-subtle">{fmtDays(Number(balance.consumed) + Number(balance.reserved))} unpaid day(s) taken or pending this year</p>
            </div>
          )}
          {balance && balance.paid && (
            <div className="border-t border-border pt-3">
              <p className="text-[12px] text-muted">{balance.leaveTypeCode} available</p>
              <p className="text-[15px] font-medium tabular-nums">
                {fmtDays(balance.available)}
                {ev?.balances[0] && <span className="text-muted"> → {fmtDays(ev.balances[0].availableAfter)}</span>}
              </p>
              {balance.reserved > 0 && <p className="text-[11px] text-subtle">{fmtDays(balance.reserved)} reserved by pending requests</p>}
            </div>
          )}
          {ev?.policyVersion && <p className="flex items-center gap-1 text-[11px] text-subtle"><Info className="h-3 w-3" /> Policy v{ev.policyVersion} (effective {ev.policyEffectiveFrom})</p>}
          <AnimatePresence mode="popLayout">
            {checks.length > 0 && (
              <motion.div key="checks" initial={{ opacity: 0 }} animate={{ opacity: 1 }} className="border-t border-border pt-3">
                <ChecksList checks={checks} />
                {checks.some((c) => c.code === "SUFFICIENT_BALANCE" && c.status === "FAIL") && (
                  <p className="mt-2 text-[12px] text-muted">Not enough balance? Use <b>Combine leave types</b> to take the rest as Leave Without Pay.</p>
                )}
              </motion.div>
            )}
          </AnimatePresence>
          {preview.isError && <p className="text-[12px] text-danger">{errorMessage(preview.error)}</p>}
        </aside>
      </form>
    </Dialog>
  );
}
