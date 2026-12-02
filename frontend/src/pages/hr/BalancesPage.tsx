import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { Scale, Search } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { Balance, Page } from "@/lib/types";
import { fmtDate, fmtDays, newIdempotencyKey } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, EmptyState, Field, Input, NativeSelect, PageHeader, Skeleton } from "@/components/ui/primitives";
import { ConfirmDialog } from "@/components/ui/dialog";

interface EmployeeRef { id: string; employeeCode: string; fullName: string; departmentName: string | null }
interface LedgerEntry { id: string; type: string; amount: number; effectiveDate: string; reason: string | null; createdAt: string }
interface Discrepancy { balanceId: string; employeeId: string; leaveTypeId: string; year: number; bucket: string; cached: number; ledger: number }

export function BalancesPage() {
  const qc = useQueryClient();
  const [q, setQ] = useState("");
  const [emp, setEmp] = useState<EmployeeRef | null>(null);
  const [year, setYear] = useState(new Date().getFullYear());
  const [ledgerType, setLedgerType] = useState<string | null>(null);
  const [adj, setAdj] = useState({ leaveTypeId: "", amount: "", reason: "" });
  const [confirm, setConfirm] = useState(false);
  const search = useQuery({ queryKey: ["employees", "search", q], queryFn: () => api<Page<EmployeeRef>>(`/employees?q=${encodeURIComponent(q)}&size=8&status=ACTIVE`), enabled: q.length >= 2 });
  const balances = useQuery({ queryKey: ["balances", emp?.id, year], queryFn: () => api<Balance[]>(`/leave/balances/${emp!.id}?year=${year}`), enabled: !!emp });
  const ledger = useQuery({ queryKey: ["ledger", emp?.id, ledgerType, year], queryFn: () => api<LedgerEntry[]>(`/leave/balances/${emp!.id}/ledger?leaveTypeId=${ledgerType}&year=${year}`), enabled: !!emp && !!ledgerType });
  const recon = useQuery({ queryKey: ["reconciliation", year], queryFn: () => api<Discrepancy[]>(`/leave/balances/reconciliation?year=${year}`), enabled: false });
  const adjust = useMutation({
    mutationFn: () => api<Balance>("/leave/balances/adjustments", { method: "POST", headers: { "Idempotency-Key": newIdempotencyKey() },
      body: { employeeId: emp!.id, leaveTypeId: adj.leaveTypeId, year, amount: Number(adj.amount), reason: adj.reason } }),
    onSuccess: () => { toast.success("Balance adjusted and recorded in the ledger"); setConfirm(false); setAdj({ leaveTypeId: "", amount: "", reason: "" }); qc.invalidateQueries({ queryKey: ["balances"] }); qc.invalidateQueries({ queryKey: ["ledger"] }); },
    onError: (e) => { toast.error(errorMessage(e)); setConfirm(false); },
  });
  const valid = adj.leaveTypeId && adj.amount && Number(adj.amount) !== 0 && Number(adj.amount) % 0.5 === 0 && adj.reason.trim().length > 2;

  return (
    <>
      <PageHeader title="Leave balances" description="Inspect ledger-backed balances, make audited adjustments and reconcile."
        actions={<Button variant="secondary" loading={recon.isFetching} onClick={() => recon.refetch()}><Scale /> Reconcile {year}</Button>} />
      {recon.data && (
        <Card className="mb-5 px-5 py-3 text-[13px]">
          {recon.data.length === 0 ? <p className="text-success">All cached balances match their ledgers for {year}.</p>
            : <p className="text-danger">{recon.data.length} discrepancy(ies) found. See the exception queue for details.</p>}
        </Card>
      )}
      <div className="grid gap-5 lg:grid-cols-[320px_1fr]">
        <Card className="h-fit p-4">
          <Field label="Find employee" htmlFor="emp-q"><div className="relative"><Search className="absolute left-2.5 top-2.5 h-4 w-4 text-subtle" />
            <Input id="emp-q" className="pl-8" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Name, code or email" /></div></Field>
          <ul className="mt-2">{search.data?.items.map((e) => (
            <li key={e.id}><button onClick={() => { setEmp(e); setLedgerType(null); }} className={`w-full rounded-lg px-3 py-2 text-left text-[13px] hover:bg-surface-2 ${emp?.id === e.id ? "bg-surface-2" : ""}`}>
              <span className="font-medium">{e.fullName}</span> <span className="text-muted">· {e.employeeCode} · {e.departmentName}</span></button></li>
          ))}</ul>
          <Field label="Year" htmlFor="yr" className="mt-4"><Input id="yr" type="number" value={year} onChange={(e) => setYear(Number(e.target.value))} /></Field>
        </Card>
        {!emp ? <Card><EmptyState icon={<Scale />} title="Select an employee" description="Search to view balances and the ledger." /></Card> : (
          <div className="space-y-5">
            <Card>
              <CardHeader title={`${emp.fullName} · ${year}`} />
              {balances.isLoading ? <Skeleton className="m-5 h-24" /> : (
                <table className="w-full border-t border-border text-[13px]">
                  <thead><tr className="text-left text-[12px] text-muted"><th className="px-5 py-2 font-medium">Type</th><th className="text-right font-medium">Entitled</th><th className="text-right font-medium">Used</th><th className="text-right font-medium">Pending</th><th className="px-5 text-right font-medium">Available</th></tr></thead>
                  <tbody>{balances.data?.map((b) => (
                    <tr key={b.leaveTypeId} className="cursor-pointer border-t border-border hover:bg-surface-2/60" onClick={() => setLedgerType(b.leaveTypeId)}>
                      <td className="px-5 py-2 font-medium">{b.leaveTypeCode} {ledgerType === b.leaveTypeId && <Badge tone="primary">ledger</Badge>}</td>
                      <td className="text-right tabular-nums">{fmtDays(b.entitled)}</td><td className="text-right tabular-nums">{fmtDays(b.consumed)}</td>
                      <td className="text-right tabular-nums">{fmtDays(b.reserved)}</td><td className="px-5 text-right font-semibold tabular-nums">{fmtDays(b.available)}</td>
                    </tr>
                  ))}</tbody>
                </table>
              )}
            </Card>
            {ledgerType && (
              <Card>
                <CardHeader title="Ledger" description="Append-only transactions behind this balance" />
                <ul className="divide-y divide-border border-t border-border text-[13px]">{ledger.data?.map((t) => (
                  <li key={t.id} className="flex items-center gap-3 px-5 py-2">
                    <Badge>{t.type.replaceAll("_", " ").toLowerCase()}</Badge>
                    <span className={`w-14 text-right font-medium tabular-nums ${t.amount < 0 ? "text-danger" : ""}`}>{t.amount > 0 ? "+" : ""}{fmtDays(t.amount)}</span>
                    <span className="flex-1 truncate text-muted">{t.reason}</span>
                    <span className="text-[11.5px] text-subtle">{fmtDate(t.effectiveDate)}</span>
                  </li>
                ))}</ul>
              </Card>
            )}
            <Card>
              <CardHeader title="Adjust balance" description="Recorded in the ledger and audit log. Large adjustments are flagged for second review." />
              <div className="grid gap-3 border-t border-border px-5 py-4 sm:grid-cols-[140px_120px_1fr_auto] sm:items-end">
                <Field label="Leave type" htmlFor="at"><NativeSelect id="at" value={adj.leaveTypeId} onChange={(e) => setAdj({ ...adj, leaveTypeId: e.target.value })}>
                  <option value="">Select…</option>{balances.data?.map((b) => <option key={b.leaveTypeId} value={b.leaveTypeId}>{b.leaveTypeCode}</option>)}</NativeSelect></Field>
                <Field label="Days (±)" htmlFor="aa"><Input id="aa" type="number" step="0.5" value={adj.amount} onChange={(e) => setAdj({ ...adj, amount: e.target.value })} /></Field>
                <Field label="Reason" htmlFor="ar"><Input id="ar" value={adj.reason} maxLength={500} onChange={(e) => setAdj({ ...adj, reason: e.target.value })} /></Field>
                <Button disabled={!valid} onClick={() => setConfirm(true)}>Review</Button>
              </div>
            </Card>
          </div>
        )}
      </div>
      <ConfirmDialog open={confirm} onOpenChange={setConfirm} title="Confirm balance adjustment" confirmLabel="Apply adjustment" loading={adjust.isPending} onConfirm={() => adjust.mutate()}
        description={`${Number(adj.amount) > 0 ? "+" : ""}${adj.amount} day(s) for ${emp?.fullName} (${year}). Reason: ${adj.reason}`} />
    </>
  );
}
