import { useMemo, useState } from "react";
import { Link, useSearchParams } from "react-router";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { AnimatePresence, motion } from "motion/react";
import { addMonths, eachDayOfInterval, endOfMonth, endOfWeek, format, isSameMonth, parseISO, startOfMonth, startOfWeek } from "date-fns";
import { ChevronLeft, ChevronRight } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { CalendarView } from "@/lib/types";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, ErrorState, PageHeader, Switch } from "@/components/ui/primitives";
import { CalendarSubscribeButton } from "@/components/leave/CalendarSubscribeDialog";

export function CalendarPage() {
  const { can } = useAuth();
  const [params, setParams] = useSearchParams();
  const scopes = [
    { id: "SELF", label: "Me", ok: true },
    { id: "TEAM", label: "Team", ok: can("leave.calendar.team", "leave.calendar.org") },
    { id: "ORG", label: "Organization", ok: can("leave.calendar.org") },
  ].filter((s) => s.ok);
  const scope = scopes.find((s) => s.id === params.get("scope"))?.id ?? (scopes.length > 1 ? scopes[1]!.id : "SELF");
  const [month, setMonth] = useState(() => startOfMonth(new Date()));
  const [direction, setDirection] = useState(0);
  const [includePending, setIncludePending] = useState(true);
  const gridStart = startOfWeek(month, { weekStartsOn: 1 });
  const gridEnd = endOfWeek(endOfMonth(month), { weekStartsOn: 1 });
  const from = format(gridStart, "yyyy-MM-dd");
  const to = format(gridEnd, "yyyy-MM-dd");

  const q = useQuery({
    queryKey: ["calendar", scope, from, to, includePending],
    queryFn: () => api<CalendarView>(`/leave/calendar?scope=${scope}&from=${from}&to=${to}&includePending=${includePending}`),
    placeholderData: keepPreviousData,
  });
  const days = useMemo(() => eachDayOfInterval({ start: gridStart, end: gridEnd }), [from, to]); // eslint-disable-line
  const holidays = new Map(q.data?.holidays.map((h) => [h.date, h.name]));
  const working = new Set(q.data?.workingDays ?? ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"]);
  const go = (n: number) => { setDirection(n); setMonth((m) => addMonths(m, n)); };

  return (
    <>
      <PageHeader title="Calendar" description={q.data ? `Times in ${q.data.timezone}. Pending requests are shown striped.` : " "}
        actions={<div className="flex flex-wrap items-center gap-2">
          <CalendarSubscribeButton />
          <div role="tablist" aria-label="Calendar scope" className="flex rounded-lg border border-border bg-surface p-0.5">
            {scopes.map((s) => (
              <button key={s.id} role="tab" aria-selected={scope === s.id} onClick={() => setParams({ scope: s.id })}
                className={cn("relative rounded-md px-3 py-1 text-[13px] font-medium", scope === s.id ? "text-fg" : "text-muted hover:text-fg")}>
                {scope === s.id && <motion.span layoutId="scope-pill" className="absolute inset-0 rounded-md bg-surface-2 ring-1 ring-border" />}
                <span className="relative">{s.label}</span>
              </button>
            ))}
          </div>
        </div>} />
      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-center gap-3 border-b border-border px-4 py-3">
          <Button variant="ghost" size="icon" onClick={() => go(-1)} aria-label="Previous month"><ChevronLeft /></Button>
          <h2 className="w-40 text-center text-[15px] font-semibold" aria-live="polite">{format(month, "MMMM yyyy")}</h2>
          <Button variant="ghost" size="icon" onClick={() => go(1)} aria-label="Next month"><ChevronRight /></Button>
          <Button variant="secondary" size="sm" onClick={() => { setDirection(0); setMonth(startOfMonth(new Date())); }}>Today</Button>
          <label className="ml-auto flex items-center gap-2 text-[13px] text-muted">
            <Switch checked={includePending} onCheckedChange={setIncludePending} aria-label="Show pending requests" /> Show pending
          </label>
        </div>
        {q.isError ? <ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} /> : (
          <div className="overflow-x-auto">
            <div className="min-w-[720px]">
              <div className="grid grid-cols-7 border-b border-border bg-surface-2/50 text-[11.5px] font-medium text-muted">
                {["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"].map((d) => <div key={d} className="px-2.5 py-2">{d}</div>)}
              </div>
              <AnimatePresence mode="popLayout" initial={false} custom={direction}>
                <motion.div key={from} className="grid grid-cols-7" custom={direction}
                  initial={{ opacity: 0, x: direction * 24 }} animate={{ opacity: 1, x: 0 }} exit={{ opacity: 0, x: direction * -24 }}
                  transition={{ duration: 0.22, ease: [0.16, 1, 0.3, 1] }}>
                  {days.map((day) => {
                    const iso = format(day, "yyyy-MM-dd");
                    const entries = q.data?.entries.filter((e) => e.startDate <= iso && e.endDate >= iso) ?? [];
                    const holiday = holidays.get(iso);
                    const weekend = !working.has(format(day, "EEEE").toUpperCase());
                    const isToday = q.data?.today === iso;
                    return (
                      <div key={iso} className={cn("min-h-[104px] border-b border-r border-border p-1.5 [&:nth-child(7n)]:border-r-0",
                        !isSameMonth(day, month) && "bg-surface-2/40 text-subtle", (weekend || holiday) && "bg-surface-2/60")}>
                        <div className="flex items-center justify-between px-1">
                          <span className={cn("grid h-6 w-6 place-items-center rounded-full text-[12px]", isToday && "bg-primary font-semibold text-primary-fg")}>{format(day, "d")}</span>
                          {holiday && <span className="truncate text-[10.5px] font-medium text-danger" title={holiday}>{holiday}</span>}
                        </div>
                        <ul className="mt-1 space-y-0.5">
                          {entries.slice(0, 3).map((e) => {
                            const half = (e.startDate === iso && e.startPortion !== "FULL") || (e.endDate === iso && e.endPortion !== "FULL");
                            return (
                              <li key={e.requestId}>
                                <Link to={`/leave/requests/${e.requestId}`} title={`${e.employeeName} · ${e.leaveTypeCode} · ${e.status.toLowerCase()}${half ? " · half day" : ""}`}
                                  className={cn("block truncate rounded px-1.5 py-0.5 text-[11px] font-medium transition-opacity hover:opacity-80", e.own && "ring-1 ring-inset ring-fg/20")}
                                  style={{
                                    color: e.color, background: e.status === "PENDING" ? `repeating-linear-gradient(135deg, ${e.color}22 0 4px, transparent 4px 8px)` : `${e.color}1f`,
                                    opacity: weekend || holiday ? 0.5 : 1,
                                  }}>
                                  {half && "½ "}{scope === "SELF" ? e.leaveTypeCode : e.employeeName.split(" ")[0]} {scope !== "SELF" && <span className="opacity-70">{e.leaveTypeCode}</span>}
                                </Link>
                              </li>
                            );
                          })}
                          {entries.length > 3 && <li className="px-1.5 text-[10.5px] text-muted">+{entries.length - 3} more</li>}
                        </ul>
                      </div>
                    );
                  })}
                </motion.div>
              </AnimatePresence>
            </div>
          </div>
        )}
      </Card>
      {q.data && q.data.entries.length > 0 && (
        <p className="mt-3 text-[12px] text-muted">{q.data.entries.length} request(s) in view · {parseISO(q.data.from).toDateString()} – {parseISO(q.data.to).toDateString()}</p>
      )}
    </>
  );
}
