import { useState } from "react";
import { Link, useSearchParams } from "react-router";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { motion } from "motion/react";
import { CalendarPlus, ChevronLeft, ChevronRight, FileText, Layers, Paperclip } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { LeaveStatus, Page, RequestView } from "@/lib/types";
import { fadeUp, stagger } from "@/lib/motion";
import { fmtDate, fmtDays, fmtRange } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, EmptyState, ErrorState, NativeSelect, PageHeader, Skeleton } from "@/components/ui/primitives";
import { StatusBadge, TypeChip, portionLabel } from "@/components/StatusBadge";
import { ApplyLeaveDialog } from "@/components/leave/ApplyLeaveDialog";
import { CombinedLeaveDialog } from "@/components/leave/CombinedLeaveDialog";

export function RequestTable({ items, showEmployee }: { items: RequestView[]; showEmployee?: boolean }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[640px] text-left text-[13px]">
        <thead>
          <tr className="border-b border-border text-[12px] text-muted">
            {showEmployee && <th className="px-5 py-2.5 font-medium">Employee</th>}
            <th className="px-5 py-2.5 font-medium">Type</th>
            <th className="px-3 py-2.5 font-medium">Dates</th>
            <th className="px-3 py-2.5 text-right font-medium">Days</th>
            <th className="px-3 py-2.5 font-medium">Status</th>
            <th className="px-5 py-2.5 font-medium">Updated</th>
          </tr>
        </thead>
        <motion.tbody variants={stagger} initial="hidden" animate="show">
          {items.map((r) => (
            <motion.tr key={r.id} variants={fadeUp} className="group border-b border-border last:border-0 hover:bg-surface-2/70">
              {showEmployee && <td className="px-5 py-3"><p className="font-medium">{r.employee?.name}</p><p className="text-[12px] text-muted">{r.employee?.departmentName}</p></td>}
              <td className="px-5 py-3"><TypeChip code={r.leaveType.code} color={r.leaveType.color} name={r.leaveType.name} /></td>
              <td className="px-3 py-3">
                <Link to={`/leave/requests/${r.id}`} className="font-medium hover:text-primary hover:underline">{fmtRange(r.startDate, r.endDate)}</Link>
                <p className="flex items-center gap-1.5 text-[12px] text-muted">{portionLabel(r.startDate, r.endDate, r.startPortion, r.endPortion, r.hours)}
                  {r.documentCount > 0 && <span className="inline-flex items-center gap-0.5"><Paperclip className="h-3 w-3" />{r.documentCount}</span>}
                  {r.combinedGroupId && <span className="inline-flex items-center gap-0.5 text-primary" title="Part of a combined leave"><Layers className="h-3 w-3" />Combined</span>}</p>
              </td>
              <td className="px-3 py-3 text-right font-medium tabular-nums">{fmtDays(r.chargeableDays)}</td>
              <td className="px-3 py-3"><StatusBadge status={r.status} /></td>
              <td className="px-5 py-3 text-[12px] text-muted">{fmtDate(r.decidedAt ?? r.cancelledAt ?? r.submittedAt ?? r.createdAt, "d MMM, HH:mm")}</td>
            </motion.tr>
          ))}
        </motion.tbody>
      </table>
    </div>
  );
}

export function MyLeavePage() {
  const [status, setStatus] = useState<LeaveStatus | "">("");
  const [page, setPage] = useState(0);
  const [params, setParams] = useSearchParams();
  // "?apply=1" / "?combine=1" (from the dashboard, command search or the mobile bar) open the forms directly.
  const applyOpen = params.get("apply") === "1";
  const setApplyOpen = (open: boolean) => setParams(open ? { apply: "1" } : {}, { replace: true });
  const combineOpen = params.get("combine") === "1";
  const setCombineOpen = (open: boolean) => setParams(open ? { combine: "1" } : {}, { replace: true });
  const q = useQuery({
    queryKey: ["requests", "mine", status, page],
    queryFn: () => api<Page<RequestView>>(`/leave/requests/mine?page=${page}&size=15${status ? `&status=${status}` : ""}`),
    placeholderData: keepPreviousData,
  });

  return (
    <>
      <PageHeader title="My leave" description="All your requests, drafts and decisions."
        actions={<>
          <Button variant="secondary" onClick={() => setCombineOpen(true)}><Layers /> Combine leave types</Button>
          <Button onClick={() => setApplyOpen(true)}><CalendarPlus /> Apply for leave</Button>
        </>} />
      <Card>
        <div className="flex flex-wrap items-center gap-3 border-b border-border px-5 py-3">
          <label htmlFor="status" className="text-[12.5px] text-muted">Status</label>
          <NativeSelect id="status" className="w-40" value={status} onChange={(e) => { setStatus(e.target.value as LeaveStatus | ""); setPage(0); }}>
            <option value="">All</option>
            {["DRAFT", "PENDING", "APPROVED", "REJECTED", "CANCELLED"].map((s) => <option key={s} value={s}>{s.charAt(0) + s.slice(1).toLowerCase()}</option>)}
          </NativeSelect>
          <span className="ml-auto text-[12px] text-muted">{q.data ? `${q.data.totalItems} request(s)` : ""}</span>
        </div>
        {q.isLoading ? <div className="space-y-2 p-5">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-10" />)}</div>
          : q.isError ? <ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} />
          : q.data!.items.length === 0 ? <EmptyState icon={<FileText />} title="No requests" description="Requests you submit or save as drafts appear here." />
          : <RequestTable items={q.data!.items} />}
        {q.data && q.data.totalPages > 1 && (
          <div className="flex items-center justify-end gap-2 border-t border-border px-5 py-2.5">
            <span className="text-[12px] text-muted">Page {page + 1} of {q.data.totalPages}</span>
            <Button variant="secondary" size="icon" className="h-8 w-8" disabled={page === 0} onClick={() => setPage(page - 1)} aria-label="Previous page"><ChevronLeft /></Button>
            <Button variant="secondary" size="icon" className="h-8 w-8" disabled={page + 1 >= q.data.totalPages} onClick={() => setPage(page + 1)} aria-label="Next page"><ChevronRight /></Button>
          </div>
        )}
      </Card>
      <ApplyLeaveDialog open={applyOpen} onOpenChange={setApplyOpen} />
      <CombinedLeaveDialog open={combineOpen} onOpenChange={setCombineOpen} />
    </>
  );
}
