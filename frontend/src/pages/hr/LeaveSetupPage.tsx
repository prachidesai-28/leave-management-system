import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { motion } from "motion/react";
import { toast } from "sonner";
import { Plus, Trash2 } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { Eligibility, HolidayView, LeaveSettingsView, LeaveTypeView } from "@/lib/types";
import { cn, fmtDate } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, Field, Input, NativeSelect, PageHeader, Skeleton, Switch, Textarea } from "@/components/ui/primitives";
import { ConfirmDialog, Dialog } from "@/components/ui/dialog";
import type { PolicyDoc, PolicyVersion } from "../leave/PoliciesPage";
import { ApprovalChainCard } from "@/components/leave/Approvals";

const TABS = ["Leave types & policies", "Approval chain", "Holidays", "Calendar & settings", "Staffing rules", "Policy documents"] as const;
const DAYS = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"];

function useInvalidate() {
  const qc = useQueryClient();
  return (...keys: string[]) => keys.forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
}

function PolicyForm({ type, latest, onDone }: { type: LeaveTypeView; latest?: PolicyVersion; onDone: () => void }) {
  const inv = useInvalidate();
  const r = (latest?.rules ?? {}) as Record<string, unknown>;
  const [f, setF] = useState<Record<string, unknown>>({
    effectiveFrom: "", annualAllocation: r.annualAllocation ?? 12, accrualMethod: r.accrualMethod ?? "UPFRONT", prorateOnJoin: r.prorateOnJoin ?? true,
    carryForwardMax: r.carryForwardMax ?? 0, carryForwardExpiryMonths: r.carryForwardExpiryMonths ?? "", reservePending: r.reservePending ?? true,
    allowNegative: r.allowNegative ?? false, maxConsecutiveDays: r.maxConsecutiveDays ?? "", minNoticeDays: r.minNoticeDays ?? 0,
    documentRequiredAfterDays: r.documentRequiredAfterDays ?? "", allowCancelAfterApproval: r.allowCancelAfterApproval ?? true,
    countNonWorkingDays: r.countNonWorkingDays ?? false, allowBackdated: r.allowBackdated ?? false, notes: r.notes ?? "",
  });
  const save = useMutation({
    mutationFn: () => api(`/leave/config/types/${type.id}/policies`, { method: "POST", body: {
      ...f, annualAllocation: Number(f.annualAllocation), carryForwardMax: Number(f.carryForwardMax), minNoticeDays: Number(f.minNoticeDays),
      carryForwardExpiryMonths: f.carryForwardExpiryMonths === "" ? null : Number(f.carryForwardExpiryMonths),
      maxConsecutiveDays: f.maxConsecutiveDays === "" ? null : Number(f.maxConsecutiveDays),
      documentRequiredAfterDays: f.documentRequiredAfterDays === "" ? null : Number(f.documentRequiredAfterDays) } }),
    onSuccess: () => { toast.success("New policy version created"); inv("policies"); onDone(); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const num = (k: string, label: string, hint?: string) => (
    <Field label={label} htmlFor={k} hint={hint}><Input id={k} type="number" step="0.5" value={String(f[k] ?? "")} onChange={(e) => setF({ ...f, [k]: e.target.value })} /></Field>);
  const bool = (k: string, label: string) => (
    <label className="flex items-center justify-between gap-3 rounded-lg border border-border px-3 py-2 text-[13px]">{label}<Switch checked={!!f[k]} onCheckedChange={(v) => setF({ ...f, [k]: v })} /></label>);
  return (
    <div className="space-y-4">
      <p className="rounded-lg bg-warning-soft px-3 py-2 text-[12.5px] text-warning">Policy versions are immutable. This creates v{(latest?.versionNo ?? 0) + 1}; the current version ends the day before it takes effect. Existing requests keep the version they were evaluated with.</p>
      <div className="grid gap-3 sm:grid-cols-3">
        <Field label="Effective from" htmlFor="ef"><Input id="ef" type="date" value={String(f.effectiveFrom)} onChange={(e) => setF({ ...f, effectiveFrom: e.target.value })} /></Field>
        {num("annualAllocation", "Annual allocation")}
        <Field label="Accrual" htmlFor="am"><NativeSelect id="am" value={String(f.accrualMethod)} onChange={(e) => setF({ ...f, accrualMethod: e.target.value })}>
          <option value="UPFRONT">Upfront (1 Jan)</option><option value="MONTHLY">Monthly</option></NativeSelect></Field>
        {num("carryForwardMax", "Carry-forward cap")}
        {num("carryForwardExpiryMonths", "CF expiry (months)", "Blank = never")}
        {num("minNoticeDays", "Min notice (days)")}
        {num("maxConsecutiveDays", "Max days / request", "Blank = no limit")}
        {num("documentRequiredAfterDays", "Document beyond (days)", "Blank = never")}
      </div>
      <div className="grid gap-2 sm:grid-cols-2">
        {bool("prorateOnJoin", "Prorate for joiners")}{bool("reservePending", "Reserve days while pending")}{bool("allowNegative", "Allow negative balance")}
        {bool("allowCancelAfterApproval", "Cancel after approval (before start)")}{bool("countNonWorkingDays", "Charge weekends/holidays")}{bool("allowBackdated", "Allow past dates (60 days)")}
      </div>
      <Field label="Notes" htmlFor="pn"><Textarea id="pn" value={String(f.notes)} onChange={(e) => setF({ ...f, notes: e.target.value })} /></Field>
      <Button loading={save.isPending} disabled={!f.effectiveFrom} onClick={() => save.mutate()}>Create version</Button>
    </div>
  );
}

function TypesTab() {
  const inv = useInvalidate();
  const types = useQuery({ queryKey: ["leave-types"], queryFn: () => api<LeaveTypeView[]>("/leave/types") });
  const [sel, setSel] = useState<string | null>(null);
  const [newVersion, setNewVersion] = useState(false);
  const [creating, setCreating] = useState(false);
  const [nt, setNt] = useState({ code: "", name: "", color: "#0ea5e9", allowHalfDay: true, medical: false, paid: true, eligibleGender: "ANY" as Eligibility, generalPurpose: true, allowHourly: false });
  const type = types.data?.find((t) => t.id === (sel ?? types.data?.[0]?.id));
  const versions = useQuery({ queryKey: ["policies", type?.id], queryFn: () => api<PolicyVersion[]>(`/leave/config/types/${type!.id}/policies`), enabled: !!type });
  const toggle = useMutation({
    mutationFn: (t: LeaveTypeView) => api(`/leave/config/types/${t.id}`, { method: "PUT", body: { ...t, active: !t.active } }),
    onSuccess: () => inv("leave-types"), onError: (e) => toast.error(errorMessage(e)),
  });
  const create = useMutation({
    mutationFn: () => api("/leave/config/types", { method: "POST", body: { ...nt, active: true } }),
    onSuccess: () => { toast.success("Leave type created — add a policy version next"); setCreating(false); inv("leave-types"); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  return (
    <div className="grid gap-5 lg:grid-cols-[260px_1fr]">
      <Card className="h-fit p-2">
        {types.data?.map((t) => (
          <button key={t.id} onClick={() => setSel(t.id)} className={cn("flex w-full items-center gap-2 rounded-lg px-3 py-2 text-left text-[13.5px]", type?.id === t.id ? "bg-surface-2 font-medium" : "hover:bg-surface-2/60")}>
            <span className="h-2.5 w-2.5 rounded-full" style={{ background: t.color }} />{t.name} <span className="text-muted">{t.code}</span>
            {t.allowHourly && <Badge className="ml-auto">hourly</Badge>}
            {!t.paid && <Badge className={t.allowHourly ? "" : "ml-auto"}>unpaid</Badge>}
            {!t.active && <Badge className={t.paid ? "ml-auto" : ""}>inactive</Badge>}
          </button>
        ))}
        <Button variant="ghost" size="sm" className="mt-1 w-full" onClick={() => setCreating(true)}><Plus /> New leave type</Button>
      </Card>
      {type && (
        <Card>
          <CardHeader title={`${type.name} (${type.code})`} description={type.description ?? undefined}
            action={<div className="flex gap-2"><Button size="sm" variant="secondary" onClick={() => toggle.mutate(type)}>{type.active ? "Deactivate" : "Activate"}</Button>
              <Button size="sm" onClick={() => setNewVersion(true)}><Plus /> New policy version</Button></div>} />
          {versions.isLoading ? <Skeleton className="m-5 h-24" /> : (
            <table className="w-full border-t border-border text-[13px]"><thead><tr className="text-left text-[12px] text-muted"><th className="px-5 py-2 font-medium">Version</th><th className="font-medium">Effective</th><th className="font-medium">Allocation</th><th className="font-medium">Accrual</th><th className="px-5 font-medium">Carry-forward</th></tr></thead>
              <tbody>{versions.data?.map((v) => { const r = v.rules as Record<string, unknown>; return (
                <tr key={v.id} className="border-t border-border"><td className="px-5 py-2 font-medium">v{v.versionNo}</td><td>{fmtDate(v.effectiveFrom)} → {v.effectiveTo ? fmtDate(v.effectiveTo) : "open"}</td>
                  <td>{String(r.annualAllocation)}</td><td>{String(r.accrualMethod)}</td><td className="px-5">{String(r.carryForwardMax)}{r.carryForwardExpiryMonths ? ` (${String(r.carryForwardExpiryMonths)}m)` : ""}</td></tr>); })}</tbody></table>
          )}
        </Card>
      )}
      <Dialog open={newVersion} onOpenChange={setNewVersion} side="right" title={`New ${type?.code} policy version`} className="max-w-2xl">
        {type && <PolicyForm type={type} latest={versions.data?.[0]} onDone={() => setNewVersion(false)} />}
      </Dialog>
      <Dialog open={creating} onOpenChange={setCreating} title="New leave type" footer={<Button loading={create.isPending} onClick={() => create.mutate()}>Create</Button>}>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Code" htmlFor="nc"><Input id="nc" value={nt.code} maxLength={10} onChange={(e) => setNt({ ...nt, code: e.target.value.toUpperCase() })} /></Field>
          <Field label="Name" htmlFor="nn"><Input id="nn" value={nt.name} onChange={(e) => setNt({ ...nt, name: e.target.value })} /></Field>
          <Field label="Color" htmlFor="ncol"><Input id="ncol" type="color" value={nt.color} onChange={(e) => setNt({ ...nt, color: e.target.value })} /></Field>
          <Field label="Who can take it" htmlFor="nelig"><NativeSelect id="nelig" value={nt.eligibleGender} onChange={(e) => setNt({ ...nt, eligibleGender: e.target.value as Eligibility })}>
            <option value="ANY">Everyone</option><option value="FEMALE">Women only</option><option value="MALE">Men only</option></NativeSelect></Field>
          <label className="flex items-center gap-2 text-[13px]"><input type="checkbox" checked={nt.medical} onChange={(e) => setNt({ ...nt, medical: e.target.checked })} /> Medical (restricted reasons/documents)</label>
          <label className="flex items-center gap-2 text-[13px]"><input type="checkbox" checked={!nt.paid} onChange={(e) => setNt({ ...nt, paid: !e.target.checked })} /> Unpaid (loss of pay, no balance needed)</label>
          <label className="flex items-center gap-2 text-[13px]"><input type="checkbox" checked={nt.allowHalfDay} onChange={(e) => setNt({ ...nt, allowHalfDay: e.target.checked })} /> Half days allowed</label>
          <label className="flex items-center gap-2 text-[13px]"><input type="checkbox" checked={nt.allowHourly} onChange={(e) => setNt({ ...nt, allowHourly: e.target.checked })} /> Can be taken by the hour (short leave)</label>
          <label className="flex items-center gap-2 text-[13px] sm:col-span-2"><input type="checkbox" checked={!nt.generalPurpose} onChange={(e) => setNt({ ...nt, generalPurpose: !e.target.checked })} /> Special leave (only for its own event, e.g. bereavement; never suggested automatically)</label>
        </div>
      </Dialog>
    </div>
  );
}

function HolidaysTab() {
  const inv = useInvalidate();
  const [year, setYear] = useState(new Date().getFullYear());
  const [h, setH] = useState({ date: "", name: "", location: "" });
  const locations = useQuery({ queryKey: ["employee-locations"], queryFn: () => api<string[]>("/employees/locations") });
  const [del, setDel] = useState<HolidayView | null>(null);
  const list = useQuery({ queryKey: ["holidays", year], queryFn: () => api<HolidayView[]>(`/leave/holidays?year=${year}`) });
  const add = useMutation({ mutationFn: () => api("/leave/config/holidays", { method: "POST", body: { ...h, location: h.location || null } }),
    onSuccess: () => { toast.success("Holiday added"); setH({ date: "", name: "", location: "" }); inv("holidays", "calendar"); }, onError: (e) => toast.error(errorMessage(e)) });
  const remove = useMutation({ mutationFn: (id: string) => api(`/leave/config/holidays/${id}`, { method: "DELETE" }),
    onSuccess: () => { toast.success("Holiday removed"); setDel(null); inv("holidays", "calendar"); }, onError: (e) => toast.error(errorMessage(e)) });
  return (
    <Card>
      <CardHeader title="Public holidays" description="Excluded from chargeable days. A regional holiday applies only to employees at that work location."
        action={<Input aria-label="Year" type="number" className="w-24" value={year} onChange={(e) => setYear(Number(e.target.value))} />} />
      <div className="flex flex-wrap items-end gap-3 border-t border-border px-5 py-3">
        <Field label="Date" htmlFor="hd"><Input id="hd" type="date" value={h.date} onChange={(e) => setH({ ...h, date: e.target.value })} /></Field>
        <Field label="Name" htmlFor="hn" className="flex-1"><Input id="hn" value={h.name} onChange={(e) => setH({ ...h, name: e.target.value })} /></Field>
        <Field label="Applies to" htmlFor="hl" className="w-48">
          <NativeSelect id="hl" value={h.location} onChange={(e) => setH({ ...h, location: e.target.value })}>
            <option value="">Every location</option>
            {locations.data?.map((l) => <option key={l} value={l}>{l} only</option>)}
          </NativeSelect></Field>
        <Button disabled={!h.date || !h.name} loading={add.isPending} onClick={() => add.mutate()}><Plus /> Add</Button>
      </div>
      <ul className="divide-y divide-border border-t border-border">{list.data?.map((x) => (
        <li key={x.id} className="flex items-center gap-3 px-5 py-2.5 text-[13px]"><span className="w-36 text-muted">{fmtDate(x.date, "EEE, d MMM yyyy")}</span><span className="flex-1 font-medium">{x.name}</span>
          {x.location ? <Badge>{x.location} only</Badge> : <span className="text-[12px] text-subtle">All locations</span>}
          <Button variant="ghost" size="icon" className="h-8 w-8" aria-label={`Delete ${x.name}`} onClick={() => setDel(x)}><Trash2 /></Button></li>
      ))}</ul>
      <ConfirmDialog open={!!del} onOpenChange={(o) => !o && setDel(null)} title={`Delete ${del?.name}?`} confirmLabel="Delete" tone="danger" loading={remove.isPending}
        onConfirm={() => remove.mutate(del!.id)} description="Approved requests keep their charged days; new calculations will charge this date." />
    </Card>
  );
}

function CalendarTab() {
  const inv = useInvalidate();
  const cal = useQuery({ queryKey: ["calendar-settings"], queryFn: () => api<{ workingDays: string[]; timezone: string; version: number }>("/leave/config/calendar") });
  const settings = useQuery({ queryKey: ["leave-settings"], queryFn: () => api<LeaveSettingsView>("/leave/config/settings") });
  const [days, setDays] = useState<string[]>([]);
  const [tz, setTz] = useState("");
  const [s, setS] = useState({ approvalSlaHours: 48, largeAdjustmentThreshold: 5, maxDocumentBytes: 5242880, leaveYearStartMonth: 1, hoursPerDay: 8, compOffExpiryDays: 90 });
  const yearChanged = !!settings.data && settings.data.leaveYearStartMonth !== s.leaveYearStartMonth;
  useEffect(() => { if (cal.data) { setDays(cal.data.workingDays); setTz(cal.data.timezone); } }, [cal.data]);
  useEffect(() => { if (settings.data) setS(settings.data); }, [settings.data]);
  const saveCal = useMutation({ mutationFn: () => api("/leave/config/calendar", { method: "PUT", body: { workingDays: days, timezone: tz, version: cal.data!.version } }),
    onSuccess: () => { toast.success("Working calendar saved"); inv("calendar-settings", "calendar"); }, onError: (e) => toast.error(errorMessage(e)) });
  const saveSettings = useMutation({ mutationFn: () => api("/leave/config/settings", { method: "PUT", body: { ...s, version: settings.data!.version } }),
    onSuccess: () => { toast.success("Settings saved"); inv("leave-settings", "balances", "dashboard"); }, onError: (e) => toast.error(errorMessage(e)) });
  return (
    <div className="grid gap-5 lg:grid-cols-2">
      <Card>
        <CardHeader title="Working calendar" description="Working days and the organization timezone used for 'today', notice periods and SLAs." />
        <div className="space-y-4 border-t border-border px-5 py-4">
          <div className="flex flex-wrap gap-2">{DAYS.map((d) => (
            <button key={d} aria-pressed={days.includes(d)} onClick={() => setDays(days.includes(d) ? days.filter((x) => x !== d) : [...days, d])}
              className={cn("rounded-lg border px-3 py-1.5 text-[12.5px]", days.includes(d) ? "border-primary bg-primary-soft text-primary" : "border-border text-muted")}>{d.slice(0, 3)}</button>
          ))}</div>
          <Field label="Timezone (IANA)" htmlFor="tz"><Input id="tz" value={tz} onChange={(e) => setTz(e.target.value)} /></Field>
          <Button loading={saveCal.isPending} onClick={() => saveCal.mutate()}>Save calendar</Button>
        </div>
      </Card>
      <Card>
        <CardHeader title="Workflow settings" />
        <div className="grid gap-3 border-t border-border px-5 py-4">
          <Field label="Approval SLA (hours)" htmlFor="sla"><Input id="sla" type="number" value={s.approvalSlaHours} onChange={(e) => setS({ ...s, approvalSlaHours: Number(e.target.value) })} /></Field>
          <Field label="Flag adjustments of at least (days)" htmlFor="lat"><Input id="lat" type="number" step="0.5" value={s.largeAdjustmentThreshold} onChange={(e) => setS({ ...s, largeAdjustmentThreshold: Number(e.target.value) })} /></Field>
          <Field label="Max document size (bytes)" htmlFor="mds"><Input id="mds" type="number" value={s.maxDocumentBytes} onChange={(e) => setS({ ...s, maxDocumentBytes: Number(e.target.value) })} /></Field>
          <Field label="Leave year starts in" htmlFor="lys" hint="Balances, allocations, carry-forward and year-end lapse follow this year."
            error={yearChanged ? "Change this before the year starts. Existing balances are not moved; check them after saving." : undefined}>
            <NativeSelect id="lys" value={s.leaveYearStartMonth} onChange={(e) => setS({ ...s, leaveYearStartMonth: Number(e.target.value) })}>
              {["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"].map((m, i) => <option key={m} value={i + 1}>{m}{i === 0 ? " (calendar year)" : i === 3 ? " (April-March)" : ""}</option>)}
            </NativeSelect></Field>
          <Field label="Working hours per day" htmlFor="hpd" hint="Hourly leave is charged as hours / this number of days."><Input id="hpd" type="number" min={1} max={24} step="0.5" value={s.hoursPerDay} onChange={(e) => setS({ ...s, hoursPerDay: Number(e.target.value) })} /></Field>
          <Field label="Comp-off expires after (days)" htmlFor="coe" hint="Counted from the day worked; unused comp-off lapses."><Input id="coe" type="number" min={7} max={366} value={s.compOffExpiryDays} onChange={(e) => setS({ ...s, compOffExpiryDays: Number(e.target.value) })} /></Field>
          <Button loading={saveSettings.isPending} onClick={() => saveSettings.mutate()}>Save settings</Button>
        </div>
      </Card>
    </div>
  );
}

function StaffingTab() {
  const inv = useInvalidate();
  const rules = useQuery({ queryKey: ["staffing-rules"], queryFn: () => api<{ id: string; departmentId: string | null; maxAbsentPercent: number; minPresent: number | null; active: boolean }[]>("/leave/config/staffing-rules") });
  const depts = useQuery({ queryKey: ["departments"], queryFn: () => api<{ id: string; name: string }[]>("/departments") });
  const [n, setN] = useState({ departmentId: "", maxAbsentPercent: 30, minPresent: "" });
  const add = useMutation({ mutationFn: () => api("/leave/config/staffing-rules", { method: "POST", body: { departmentId: n.departmentId || null, maxAbsentPercent: n.maxAbsentPercent, minPresent: n.minPresent === "" ? null : Number(n.minPresent), active: true } }),
    onSuccess: () => { toast.success("Rule saved"); inv("staffing-rules", "staffing"); }, onError: (e) => toast.error(errorMessage(e)) });
  const del = useMutation({ mutationFn: (id: string) => api(`/leave/config/staffing-rules/${id}`, { method: "DELETE" }), onSuccess: () => inv("staffing-rules", "staffing"), onError: (e) => toast.error(errorMessage(e)) });
  return (
    <Card>
      <CardHeader title="Staffing rules" description="A department rule overrides the organization default." />
      <ul className="divide-y divide-border border-t border-border">{rules.data?.map((r) => (
        <li key={r.id} className="flex items-center gap-3 px-5 py-2.5 text-[13px]"><span className="flex-1 font-medium">{r.departmentId ? depts.data?.find((d) => d.id === r.departmentId)?.name : "Organization default"}</span>
          <span>max {r.maxAbsentPercent}% absent{r.minPresent != null && ` · min ${r.minPresent} present`}</span>
          <Button variant="ghost" size="icon" className="h-8 w-8" aria-label="Delete rule" onClick={() => del.mutate(r.id)}><Trash2 /></Button></li>
      ))}</ul>
      <div className="flex flex-wrap items-end gap-3 border-t border-border px-5 py-3">
        <Field label="Department" htmlFor="rd"><NativeSelect id="rd" value={n.departmentId} onChange={(e) => setN({ ...n, departmentId: e.target.value })}><option value="">Organization default</option>{depts.data?.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</NativeSelect></Field>
        <Field label="Max absent %" htmlFor="rp"><Input id="rp" type="number" value={n.maxAbsentPercent} onChange={(e) => setN({ ...n, maxAbsentPercent: Number(e.target.value) })} /></Field>
        <Field label="Min present" htmlFor="rm"><Input id="rm" type="number" value={n.minPresent} onChange={(e) => setN({ ...n, minPresent: e.target.value })} /></Field>
        <Button loading={add.isPending} onClick={() => add.mutate()}><Plus /> Add rule</Button>
      </div>
    </Card>
  );
}

function DocsTab() {
  const inv = useInvalidate();
  const docs = useQuery({ queryKey: ["policy-docs"], queryFn: () => api<PolicyDoc[]>("/leave/policy-documents") });
  const [edit, setEdit] = useState<{ id?: string; title: string; versionLabel: string; effectiveFrom: string; markdown: string } | null>(null);
  const save = useMutation({ mutationFn: () => edit!.id ? api(`/leave/policy-documents/${edit!.id}`, { method: "PUT", body: edit }) : api("/leave/policy-documents", { method: "POST", body: edit }),
    onSuccess: () => { toast.success("Draft saved"); setEdit(null); inv("policy-docs"); }, onError: (e) => toast.error(errorMessage(e)) });
  const publish = useMutation({ mutationFn: (id: string) => api(`/leave/policy-documents/${id}/publish`, { method: "POST" }),
    onSuccess: () => { toast.success("Published — the policy assistant now uses this version"); inv("policy-docs"); }, onError: (e) => toast.error(errorMessage(e)) });
  return (
    <Card>
      <CardHeader title="Policy documents" description="Versioned text used by the policy assistant. Use '## ' headings to create sections."
        action={<Button size="sm" onClick={() => setEdit({ title: "Leave Policy", versionLabel: "", effectiveFrom: "", markdown: "## Section\nText…" })}><Plus /> New version</Button>} />
      <ul className="divide-y divide-border border-t border-border">{docs.data?.map((d) => (
        <li key={d.id} className="flex items-center gap-3 px-5 py-2.5 text-[13px]">
          <span className="flex-1"><span className="font-medium">{d.title}</span> v{d.versionLabel} · effective {fmtDate(d.effectiveFrom)} · {d.sections.length} sections</span>
          <Badge tone={d.status === "PUBLISHED" ? "success" : d.status === "DRAFT" ? "warning" : "neutral"}>{d.status.toLowerCase()}</Badge>
          {d.status === "DRAFT" && <>
            <Button size="sm" variant="secondary" onClick={() => setEdit({ id: d.id, title: d.title, versionLabel: d.versionLabel, effectiveFrom: d.effectiveFrom, markdown: d.sections.map((s) => `## ${s.heading}\n${s.body}`).join("\n\n") })}>Edit</Button>
            <Button size="sm" loading={publish.isPending} onClick={() => publish.mutate(d.id)}>Publish</Button></>}
        </li>
      ))}</ul>
      <Dialog open={!!edit} onOpenChange={(o) => !o && setEdit(null)} side="right" title={edit?.id ? "Edit draft" : "New policy document"} className="max-w-2xl"
        footer={<Button loading={save.isPending} onClick={() => save.mutate()}>Save draft</Button>}>
        {edit && <div className="space-y-3">
          <div className="grid gap-3 sm:grid-cols-3">
            <Field label="Title" htmlFor="dt"><Input id="dt" value={edit.title} onChange={(e) => setEdit({ ...edit, title: e.target.value })} /></Field>
            <Field label="Version" htmlFor="dv"><Input id="dv" value={edit.versionLabel} onChange={(e) => setEdit({ ...edit, versionLabel: e.target.value })} /></Field>
            <Field label="Effective from" htmlFor="de"><Input id="de" type="date" value={edit.effectiveFrom} onChange={(e) => setEdit({ ...edit, effectiveFrom: e.target.value })} /></Field>
          </div>
          <Field label="Content (Markdown)" htmlFor="dm"><Textarea id="dm" rows={18} className="font-mono text-[12.5px]" value={edit.markdown} onChange={(e) => setEdit({ ...edit, markdown: e.target.value })} /></Field>
        </div>}
      </Dialog>
    </Card>
  );
}

export function LeaveSetupPage() {
  const [tab, setTab] = useState<(typeof TABS)[number]>(TABS[0]);
  return (
    <>
      <PageHeader title="Leave setup" description="Leave types, versioned policies, holidays, working calendar, staffing rules and policy documents." />
      <div role="tablist" aria-label="Setup sections" className="mb-5 flex flex-wrap gap-1 rounded-xl border border-border bg-surface p-1">
        {TABS.map((t) => (
          <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)} className={cn("relative rounded-lg px-3 py-1.5 text-[13px] font-medium", tab === t ? "text-fg" : "text-muted hover:text-fg")}>
            {tab === t && <motion.span layoutId="setup-tab" className="absolute inset-0 rounded-lg bg-surface-2 ring-1 ring-border" />}
            <span className="relative">{t}</span>
          </button>
        ))}
      </div>
      {tab === "Leave types & policies" && <TypesTab />}
      {tab === "Approval chain" && <ApprovalChainCard />}
      {tab === "Holidays" && <HolidaysTab />}
      {tab === "Calendar & settings" && <CalendarTab />}
      {tab === "Staffing rules" && <StaffingTab />}
      {tab === "Policy documents" && <DocsTab />}
    </>
  );
}
