import { useEffect, useState } from "react";
import { useSearchParams } from "react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, motion } from "motion/react";
import { toast } from "sonner";
import { Check, Inbox, X } from "lucide-react";
import { api, ApiError, errorMessage } from "@/lib/api";
import type { RequestView } from "@/lib/types";
import { fadeUp } from "@/lib/motion";
import { cn, fmtDate, fmtDays, fmtRange } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, EmptyState, ErrorState, PageHeader, Skeleton, Textarea } from "@/components/ui/primitives";
import { TypeChip, portionLabel } from "@/components/StatusBadge";
import { ReviewPanel } from "@/components/leave/ReviewPanel";
import { ApprovalProgress, DelegationDialog, useApproverStatus } from "@/components/leave/Approvals";
import { UserRoundCheck } from "lucide-react";
import { formatDistanceToNowStrict, parseISO } from "date-fns";

export function ApprovalsPage() {
  const qc = useQueryClient();
  const [params, setParams] = useSearchParams();
  const q = useQuery({ queryKey: ["requests", "pending-approvals"], queryFn: () => api<RequestView[]>("/leave/approvals/pending") });
  const selectedId = params.get("request") ?? q.data?.[0]?.id ?? null;
  const selected = q.data?.find((r) => r.id === selectedId) ?? null;
  const [comment, setComment] = useState("");
  const [away, setAway] = useState(false);
  const status = useApproverStatus();
  const delegatedToMe = status.data?.delegations.filter((d) => d.activeToday && d.delegateName && d.delegatorName) ?? [];
  useEffect(() => setComment(""), [selectedId]);

  const decide = useMutation({
    mutationFn: ({ r, action }: { r: RequestView; action: "approve" | "reject" }) =>
      api(`/leave/requests/${r.id}/${action}`, { method: "POST", body: { version: r.version, comment: comment.trim() || null } }),
    onSuccess: (_, { action, r }) => {
      const more = action === "approve" && r.approvalStep < r.approvalSteps.length;
      toast.success(more ? `Step ${r.approvalStep} approved. ${r.employee?.name}'s request moves to ${r.approvalSteps[r.approvalStep]?.label}.`
        : `${r.employee?.name}'s request ${action === "approve" ? "approved" : "rejected"}`);
      setParams({});
      qc.invalidateQueries();
    },
    onError: (e) => {
      toast.error(errorMessage(e));
      if (e instanceof ApiError && (e.code === "STALE_DATA" || e.code === "ALREADY_DECIDED")) qc.invalidateQueries({ queryKey: ["requests"] });
    },
  });

  return (
    <>
      <PageHeader title="Approve requests" description="Requests awaiting your decision, oldest first. Every decision is re-validated on the server."
        actions={<Button variant="secondary" onClick={() => setAway(true)}><UserRoundCheck /> Out of office</Button>} />
      <DelegationDialog open={away} onOpenChange={setAway} />
      {delegatedToMe.length > 0 && (
        <p className="mb-4 rounded-lg border border-border bg-surface px-3 py-2 text-[13px] text-muted">
          You are also approving for {delegatedToMe.map((d) => d.delegatorName).join(", ")} while they are away.
        </p>
      )}
      {q.isLoading ? <Skeleton className="h-80 rounded-xl" />
        : q.isError ? <Card><ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} /></Card>
        : q.data!.length === 0 ? <Card><EmptyState icon={<Inbox />} title="Inbox zero" description="No requests are waiting for your decision." /></Card>
        : (
          <div className="grid gap-5 lg:grid-cols-[340px_1fr]">
            <Card className="h-fit overflow-hidden">
              <ul role="listbox" aria-label="Pending requests">
                <AnimatePresence initial={false}>
                  {q.data!.map((r) => (
                    <motion.li key={r.id} layout exit={{ opacity: 0, height: 0 }} role="option" aria-selected={r.id === selectedId}>
                      <button onClick={() => setParams({ request: r.id })}
                        className={cn("w-full border-b border-border px-4 py-3 text-left transition-colors last:border-0", r.id === selectedId ? "bg-primary-soft/50" : "hover:bg-surface-2")}>
                        <div className="flex items-center justify-between gap-2">
                          <span className="truncate text-[13.5px] font-medium">{r.employee?.name}</span>
                          <TypeChip code={r.leaveType.code} color={r.leaveType.color} name={r.leaveType.name} />
                        </div>
                        <p className="text-[12.5px] text-muted">{fmtRange(r.startDate, r.endDate)} · {fmtDays(r.chargeableDays)}d
                          {r.approvalSteps.length > 1 && <> · step {r.approvalStep}/{r.approvalSteps.length}</>}</p>
                        <p className="text-[11px] text-subtle">submitted {r.submittedAt ? formatDistanceToNowStrict(parseISO(r.submittedAt), { addSuffix: true }) : "—"}</p>
                      </button>
                    </motion.li>
                  ))}
                </AnimatePresence>
              </ul>
            </Card>
            <AnimatePresence mode="wait">
              {selected && (
                <motion.div key={selected.id} variants={fadeUp} initial="hidden" animate="show" exit={{ opacity: 0 }} className="space-y-4">
                  <Card className="p-5">
                    <div className="flex flex-col gap-1 sm:flex-row sm:items-start sm:justify-between">
                      <div>
                        <p className="text-[12.5px] text-muted">{selected.employee?.departmentName} · {selected.leaveType.name}</p>
                        <h2 className="text-lg font-semibold tracking-tight">{selected.employee?.name} · {fmtRange(selected.startDate, selected.endDate)}</h2>
                        <p className="text-[13px] text-muted">{fmtDays(selected.chargeableDays)} chargeable day(s) · {portionLabel(selected.startDate, selected.endDate, selected.startPortion, selected.endPortion, selected.hours)} · submitted {fmtDate(selected.submittedAt, "d MMM, HH:mm")}</p>
                      </div>
                    </div>
                    <ApprovalProgress r={selected} className="mt-3" />
                    <p className="mt-3 rounded-lg bg-surface-2 px-3 py-2 text-[13px]">
                      {selected.reasonRestricted ? <span className="text-muted">Reason restricted (medical leave)</span> : selected.reason ?? <span className="text-muted">No reason given</span>}
                    </p>
                    <div className="mt-4 space-y-1.5">
                      <label htmlFor="decision-comment" className="text-[13px] font-medium">Comment <span className="font-normal text-muted">(required to reject)</span></label>
                      <Textarea id="decision-comment" rows={2} value={comment} onChange={(e) => setComment(e.target.value)} maxLength={1000} />
                    </div>
                    <div className="mt-3 flex gap-2">
                      <Button onClick={() => decide.mutate({ r: selected, action: "approve" })} loading={decide.isPending && decide.variables?.action === "approve"} disabled={decide.isPending}><Check /> {selected.approvalStep < selected.approvalSteps.length ? `Approve step ${selected.approvalStep}` : "Approve"}</Button>
                      <Button variant="secondary" disabled={decide.isPending} loading={decide.isPending && decide.variables?.action === "reject"}
                        onClick={() => { if (!comment.trim()) { toast.error("Add a comment explaining the rejection"); return; } decide.mutate({ r: selected, action: "reject" }); }}><X /> Reject</Button>
                    </div>
                  </Card>
                  <ReviewPanel requestId={selected.id} />
                </motion.div>
              )}
            </AnimatePresence>
          </div>
        )}
    </>
  );
}
