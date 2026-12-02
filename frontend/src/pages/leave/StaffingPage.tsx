import { useState } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { addDays, format } from "date-fns";
import { AlertTriangle, Users } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { GroupDay } from "@/lib/types";
import { cn, fmtDate, fmtDays } from "@/lib/utils";
import { Badge, Card, CardHeader, EmptyState, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton, Switch } from "@/components/ui/primitives";

interface Summary { from: string; to: string; scope: string; includesPending: boolean; conflicts: GroupDay[]; overlaps: GroupDay[]; notes: string[] }

export function StaffingPage() {
  const { can } = useAuth();
  const [from, setFrom] = useState(format(new Date(), "yyyy-MM-dd"));
  const [to, setTo] = useState(format(addDays(new Date(), 27), "yyyy-MM-dd"));
  const [scope, setScope] = useState(can("leave.org.read") ? "ORG" : "TEAM");
  const [pending, setPending] = useState(true);
  const q = useQuery({
    queryKey: ["staffing", scope, from, to, pending],
    queryFn: () => api<Summary>(`/leave/staffing?scope=${scope}&from=${from}&to=${to}&includePending=${pending}`),
    placeholderData: keepPreviousData,
  });
  return (
    <>
      <PageHeader title="Coverage" description="Days when too many people are off at once." />
      <Card className="mb-5 grid gap-3 p-4 sm:grid-cols-4">
        <Field label="From" htmlFor="sf"><Input id="sf" type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></Field>
        <Field label="To" htmlFor="st"><Input id="st" type="date" value={to} onChange={(e) => setTo(e.target.value)} /></Field>
        <Field label="Scope" htmlFor="ss"><NativeSelect id="ss" value={scope} onChange={(e) => setScope(e.target.value)}>
          <option value="TEAM">My department</option>{can("leave.org.read") && <option value="ORG">Organization (by department)</option>}</NativeSelect></Field>
        <label className="flex items-end gap-2 pb-2 text-[13px]"><Switch checked={pending} onCheckedChange={setPending} aria-label="Include pending" /> Include pending requests</label>
      </Card>
      {q.isLoading ? <Skeleton className="h-64 rounded-xl" /> : q.isError ? <Card><ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} /></Card> : (
        <div className="grid gap-5 lg:grid-cols-2">
          <Card>
            <CardHeader title="Threshold breaches" description={`${q.data!.conflicts.length} day(s)`} />
            {q.data!.conflicts.length === 0 ? <EmptyState icon={<Users />} title="No breaches" description="Absences stay within the configured thresholds." /> : (
              <ul className="divide-y divide-border border-t border-border">{q.data!.conflicts.map((g) => <DayRow key={g.date + g.groupId} g={g} />)}</ul>
            )}
          </Card>
          <Card>
            <CardHeader title="Overlapping absences" description="Days where two or more people are off" />
            {q.data!.overlaps.length === 0 ? <EmptyState title="No overlaps in this period" /> : (
              <ul className="divide-y divide-border border-t border-border">{q.data!.overlaps.map((g) => <DayRow key={g.date + g.groupId} g={g} />)}</ul>
            )}
          </Card>
          {q.data!.notes.length > 0 && <p className="text-[12px] text-muted lg:col-span-2">{q.data!.notes.join(" ")}</p>}
        </div>
      )}
    </>
  );
}

function DayRow({ g }: { g: GroupDay }) {
  return (
    <li className="px-5 py-3">
      <div className="flex items-center justify-between gap-2">
        <p className="text-[13.5px] font-medium">{fmtDate(g.date, "EEE, d MMM")} · {g.groupName}</p>
        {g.conflict ? <Badge tone="danger"><AlertTriangle className="h-3 w-3" /> Breach</Badge> : <Badge>{fmtDays(g.absentPercent)}% out</Badge>}
      </div>
      <div className="mt-2 h-1.5 overflow-hidden rounded-full bg-surface-2">
        <div className={cn("h-full rounded-full", g.conflict ? "bg-danger" : "bg-warning")} style={{ width: `${Math.min(100, Number(g.absentPercent))}%` }} />
      </div>
      <p className="mt-1.5 text-[12px] text-muted">{fmtDays(g.absent)} of {g.headcount} absent{g.thresholdPercent != null && ` · threshold ${fmtDays(g.thresholdPercent)}%`}{g.minPresent != null && ` · min present ${g.minPresent}`} — {g.explanation}</p>
      {g.absentEmployees.length > 0 && <p className="mt-0.5 text-[12px]">{g.absentEmployees.join(", ")}</p>}
    </li>
  );
}
