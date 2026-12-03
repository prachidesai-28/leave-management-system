import { useState } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { motion } from "motion/react";
import { AlertTriangle, ArrowRight, CalendarPlus, Clock, Inbox, Layers, PartyPopper, ShieldAlert, Users } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { useApproverStatus } from "@/components/leave/Approvals";
import type { Balance, Dashboard, RequestView } from "@/lib/types";
import { fadeUp, stagger } from "@/lib/motion";
import { fmtDate, fmtDays, fmtRange } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, EmptyState, ErrorState, PageHeader, Skeleton } from "@/components/ui/primitives";
import { StatusBadge, TypeChip } from "@/components/StatusBadge";
import { ApplyLeaveDialog } from "@/components/leave/ApplyLeaveDialog";

function BalanceCard({ b, onApply }: { b: Balance; onApply: () => void }) {
  if (!b.paid) return <UnpaidCard b={b} onApply={onApply} />;
  const total = Math.max(Number(b.entitled), 0.0001);
  const usedPct = Math.min(100, (Number(b.consumed) / total) * 100);
  const reservedPct = Math.min(100 - usedPct, (Number(b.reserved) / total) * 100);
  return (
    <motion.div variants={fadeUp} whileHover={{ y: -2 }} transition={{ duration: 0.15 }}>
      <Card className="group relative overflow-hidden p-5">
        <div className="absolute inset-x-0 top-0 h-0.5" style={{ background: b.color }} />
        <div className="flex items-start justify-between">
          <div>
            <p className="text-[13px] font-medium text-muted">{b.leaveTypeName}</p>
            <p className="mt-2 text-[32px] font-semibold leading-none tracking-tight tabular-nums">{fmtDays(b.available)}</p>
            <p className="mt-1 text-[12px] text-subtle">days available</p>
          </div>
          <span className="rounded-md px-1.5 py-0.5 text-[11px] font-semibold" style={{ color: b.color, background: `${b.color}1a` }}>{b.leaveTypeCode}</span>
        </div>
        <div className="mt-4 h-1.5 overflow-hidden rounded-full bg-surface-2" role="img" aria-label={`${fmtDays(b.consumed)} used, ${fmtDays(b.reserved)} pending of ${fmtDays(b.entitled)}`}>
          <motion.div className="flex h-full" initial={{ width: 0 }} animate={{ width: "100%" }} transition={{ duration: 0.6, ease: [0.16, 1, 0.3, 1] }}>
            <div style={{ width: `${usedPct}%`, background: b.color }} />
            <div style={{ width: `${reservedPct}%`, background: b.color, opacity: 0.35 }} />
          </motion.div>
        </div>
        <div className="mt-2.5 flex justify-between text-[11.5px] text-muted">
          <span>{fmtDays(b.consumed)} used · {fmtDays(b.reserved)} pending</span>
          <span>{fmtDays(b.entitled)} entitled</span>
        </div>
        <button onClick={onApply} className="mt-3 text-[12px] font-medium text-primary opacity-80 hover:opacity-100">Apply {b.leaveTypeCode} →</button>
      </Card>
    </motion.div>
  );
}

function RequestRow({ r, showEmployee }: { r: RequestView; showEmployee?: boolean }) {
  return (
    <Link to={`/leave/requests/${r.id}`} className="flex items-center gap-3 px-5 py-3 transition-colors hover:bg-surface-2">
      <TypeChip code={r.leaveType.code} color={r.leaveType.color} name={r.leaveType.name} />
      <div className="min-w-0 flex-1">
        <p className="truncate text-[13.5px] font-medium">{showEmployee ? r.employee?.name : fmtRange(r.startDate, r.endDate)}</p>
        <p className="truncate text-[12px] text-muted">{showEmployee ? fmtRange(r.startDate, r.endDate) + " · " : ""}{fmtDays(r.chargeableDays)} day(s)</p>
      </div>
      <StatusBadge status={r.status} />
    </Link>
  );
}

/** One plain sentence about the most important thing to do now, only when there is something. */
function TodoBanner({ d }: { d: Dashboard }) {
  const mine = useApproverStatus(!d.hr && !d.manager).data?.pending;
  const waiting = d.hr?.orgPending ?? d.manager?.pendingApprovals ?? mine ?? 0;
  if (!waiting) return null;
  return (
    <Link to="/leave/approvals" className="mb-6 flex items-center gap-3 rounded-xl border border-warning/40 bg-warning-soft/40 px-4 py-3 text-[13.5px] transition-colors hover:bg-warning-soft/70">
      <Inbox className="h-4 w-4 text-warning" />
      <span className="flex-1"><b>{waiting}</b> leave request{waiting === 1 ? "" : "s"} waiting for approval</span>
      <span className="flex items-center gap-1 font-medium text-primary">Review <ArrowRight className="h-4 w-4" /></span>
    </Link>
  );
}

/** Reminds employees about leave that will be lost at year end, and offers to spread it over one break. */
function UnpaidCard({ b, onApply }: { b: Balance; onApply: () => void }) {
  const taken = Number(b.consumed) + Number(b.reserved);
  return (
    <motion.div variants={fadeUp} whileHover={{ y: -2 }} transition={{ duration: 0.15 }}>
      <Card className="group relative overflow-hidden p-5">
        <div className="absolute inset-x-0 top-0 h-0.5" style={{ background: b.color }} />
        <div className="flex items-start justify-between">
          <div>
            <p className="text-[13px] font-medium text-muted">{b.leaveTypeName}</p>
            <p className="mt-2 text-[32px] font-semibold leading-none tracking-tight tabular-nums">{fmtDays(taken)}</p>
            <p className="mt-1 text-[12px] text-subtle">unpaid days this year</p>
          </div>
          <span className="rounded-md px-1.5 py-0.5 text-[11px] font-semibold" style={{ color: b.color, background: `${b.color}1a` }}>{b.leaveTypeCode}</span>
        </div>
        <p className="mt-4 text-[11.5px] text-muted">No balance needed. Deducted from salary. {fmtDays(b.reserved)} pending.</p>
        <button onClick={onApply} className="mt-3 text-[12px] font-medium text-primary opacity-80 hover:opacity-100">Apply {b.leaveTypeCode} →</button>
      </Card>
    </motion.div>
  );
}

function UseItBanner({ balances, yearEnd }: { balances: Balance[]; yearEnd: string }) {
  const lapsing = balances.filter((b) => b.lapsesAtYearEnd && !b.medical && b.paid && b.generalPurpose && Number(b.available) >= 1);
  if (lapsing.length === 0) return null;
  return (
    <motion.div variants={fadeUp}>
      <Link to="/leave/requests?combine=1" className="flex flex-wrap items-center gap-3 rounded-xl border border-primary/30 bg-primary-soft/40 px-4 py-3 text-[13.5px] transition-colors hover:bg-primary-soft/70">
        <Layers className="h-4 w-4 text-primary" />
        <span className="flex-1">Unused leave lapses on {fmtDate(yearEnd)}: {lapsing.map((b) => `${fmtDays(b.available)} ${b.leaveTypeCode}`).join(", ")}.
          {" "}Combine types into one break so none is lost.</span>
        <span className="flex items-center gap-1 font-medium text-primary">Plan it <ArrowRight className="h-4 w-4" /></span>
      </Link>
    </motion.div>
  );
}

function Stat({ icon, label, value, tone, to }: { icon: React.ReactNode; label: string; value: number | string; tone?: string; to?: string }) {
  const body = (
    <Card className="flex items-center gap-3.5 p-4 transition-shadow hover:shadow-pop">
      <div className={`grid h-9 w-9 place-items-center rounded-lg [&_svg]:h-4 [&_svg]:w-4 ${tone ?? "bg-primary-soft text-primary"}`}>{icon}</div>
      <div>
        <p className="text-[22px] font-semibold leading-none tabular-nums">{value}</p>
        <p className="mt-1 text-[12px] text-muted">{label}</p>
      </div>
    </Card>
  );
  return <motion.div variants={fadeUp}>{to ? <Link to={to}>{body}</Link> : body}</motion.div>;
}

export function DashboardPage() {
  const { user } = useAuth();
  const [applyOpen, setApplyOpen] = useState(false);
  const [applyType, setApplyType] = useState<string | undefined>();
  const q = useQuery({ queryKey: ["dashboard"], queryFn: () => api<Dashboard>("/leave/dashboard") });
  const d = q.data;
  const hour = new Date().getHours();
  const greeting = hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";

  return (
    <>
      <PageHeader title={`${greeting}, ${user?.displayName.split(" ")[0] ?? ""}`} description={d ? fmtDate(d.today, "EEEE, d MMMM yyyy") : " "}
        actions={d?.employee && <Button onClick={() => { setApplyType(undefined); setApplyOpen(true); }}><CalendarPlus /> Apply for leave</Button>} />

      {d && <TodoBanner d={d} />}

      {q.isLoading && (
        <div className="grid gap-4 sm:grid-cols-3">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-40 rounded-xl" />)}</div>
      )}
      {q.isError && <Card><ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} /></Card>}

      {d && (
        <motion.div variants={stagger} initial="hidden" animate="show" className="space-y-6">
          {d.hr && (
            <motion.div variants={stagger} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <Stat icon={<Inbox />} label="Pending in all departments" value={d.hr.orgPending} to="/leave/approvals" />
              <Stat icon={<Clock />} label={`Over ${d.hr.approvalSlaHours}h approval SLA`} value={d.hr.overSla} tone="bg-warning-soft text-warning" to="/leave/reports?report=leave.outstanding.approvals" />
              <Stat icon={<ShieldAlert />} label="Open high-severity exceptions" value={d.hr.openExceptionsBySeverity.HIGH ?? 0} tone="bg-danger-soft text-danger" to="/hr/exceptions" />
              <Stat icon={<Users />} label="Employees out today" value={d.hr.outToday} tone="bg-success-soft text-success" to="/leave/calendar?scope=ORG" />
            </motion.div>
          )}

          {d.manager && (
            <motion.div variants={fadeUp}>
              <Card>
                <CardHeader title="Your department" description={`${d.manager.teamSize} people you look after`}
                  action={<Button variant="secondary" size="sm" asChild><Link to="/leave/approvals">Review approvals <ArrowRight /></Link></Button>} />
                <div className="grid gap-px border-t border-border bg-border sm:grid-cols-3">
                  <div className="bg-surface px-5 py-4"><p className="text-[22px] font-semibold tabular-nums">{d.manager.pendingApprovals}</p><p className="text-[12px] text-muted">awaiting your decision</p></div>
                  <div className="bg-surface px-5 py-4"><p className="text-[22px] font-semibold tabular-nums">{d.manager.upcomingAbsences14d}</p><p className="text-[12px] text-muted">approved absences next 14 days</p></div>
                  <div className="bg-surface px-5 py-4">
                    <p className="flex items-center gap-1.5 text-[22px] font-semibold tabular-nums">{d.manager.staffingConflicts14d}{d.manager.staffingConflicts14d > 0 && <AlertTriangle className="h-4 w-4 text-warning" />}</p>
                    <p className="text-[12px] text-muted">days below minimum staffing</p>
                  </div>
                </div>
                {d.manager.oldestPending.length > 0 && (
                  <div className="divide-y divide-border border-t border-border">{d.manager.oldestPending.map((r) => <RequestRow key={r.id} r={r} showEmployee />)}</div>
                )}
                <div className="border-t border-border px-5 py-3 text-[12.5px] text-muted">
                  Out today: {d.manager.outToday.length ? d.manager.outToday.join(", ") : "everyone is in"}
                </div>
              </Card>
            </motion.div>
          )}

          {d.employee && (
            <>
              <UseItBanner balances={d.employee.balances} yearEnd={d.leaveYearEnd} />
              <motion.div variants={stagger} className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
                {d.employee.balances.map((b) => <BalanceCard key={b.leaveTypeId} b={b} onApply={() => { setApplyType(b.leaveTypeId); setApplyOpen(true); }} />)}
              </motion.div>
              <div className="grid gap-4 lg:grid-cols-3">
                <motion.div variants={fadeUp} className="lg:col-span-2">
                  <Card className="h-full">
                    <CardHeader title="My requests" description="Pending and upcoming leave"
                      action={<Button variant="ghost" size="sm" asChild><Link to="/leave/requests">View all</Link></Button>} />
                    {d.employee.pending.length + d.employee.upcoming.length === 0 ? (
                      <EmptyState icon={<CalendarPlus />} title="No pending or upcoming leave" description="Plan time off — your balance updates instantly." />
                    ) : (
                      <div className="divide-y divide-border border-t border-border">
                        {[...d.employee.pending, ...d.employee.upcoming].map((r) => <RequestRow key={r.id} r={r} />)}
                      </div>
                    )}
                    {d.employee.recentDecisions.length > 0 && (
                      <div className="border-t border-border px-5 py-3">
                        <p className="mb-2 text-[12px] font-medium text-muted">Recent decisions</p>
                        <ul className="space-y-1.5">
                          {d.employee.recentDecisions.map((r) => (
                            <li key={r.id} className="flex items-center justify-between text-[12.5px]">
                              <Link to={`/leave/requests/${r.id}`} className="hover:underline">{r.leaveType.code} · {fmtRange(r.startDate, r.endDate)}</Link>
                              <span className="flex items-center gap-2 text-muted">{r.decidedBy} <StatusBadge status={r.status} /></span>
                            </li>
                          ))}
                        </ul>
                      </div>
                    )}
                  </Card>
                </motion.div>
                <motion.div variants={fadeUp}>
                  <Card className="h-full">
                    <CardHeader title="Upcoming holidays" />
                    {d.employee.upcomingHolidays.length === 0 ? (
                      <EmptyState icon={<PartyPopper />} title="No holidays in the next 90 days" />
                    ) : (
                      <ul className="divide-y divide-border border-t border-border">
                        {d.employee.upcomingHolidays.map((h) => (
                          <li key={h.id} className="flex items-center gap-3 px-5 py-2.5">
                            <div className="w-10 rounded-lg border border-border text-center">
                              <div className="bg-danger-soft text-[9px] font-semibold uppercase text-danger">{fmtDate(h.date, "MMM")}</div>
                              <div className="text-[15px] font-semibold leading-6">{fmtDate(h.date, "d")}</div>
                            </div>
                            <div><p className="text-[13px] font-medium">{h.name}</p><p className="text-[11.5px] text-muted">{fmtDate(h.date, "EEEE")}{h.location && ` · ${h.location} only`}</p></div>
                          </li>
                        ))}
                      </ul>
                    )}
                  </Card>
                </motion.div>
              </div>
            </>
          )}
          {!d.employee && !d.manager && !d.hr && (
            <p className="text-[13px] text-muted">Use the menu on the left to get started.</p>
          )}
        </motion.div>
      )}
      <ApplyLeaveDialog open={applyOpen} onOpenChange={setApplyOpen} defaultTypeId={applyType} />
    </>
  );
}
