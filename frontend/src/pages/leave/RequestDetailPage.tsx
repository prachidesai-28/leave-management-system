import { useRef, useState } from "react";
import { Link, useParams } from "react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { motion } from "motion/react";
import { toast } from "sonner";
import { ArrowLeft, Download, Lock, Paperclip, Upload } from "lucide-react";
import { api, ApiError, download, errorMessage } from "@/lib/api";
import type { RequestDetail } from "@/lib/types";
import { fadeUp } from "@/lib/motion";
import { fmtDate, fmtDays, fmtRange } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, ErrorState, Skeleton, Textarea } from "@/components/ui/primitives";
import { ConfirmDialog } from "@/components/ui/dialog";
import { StatusBadge, TypeChip, portionLabel } from "@/components/StatusBadge";
import { ReviewPanel } from "@/components/leave/ReviewPanel";
import { ApprovalProgress } from "@/components/leave/Approvals";

export function RequestDetailPage() {
  const { id } = useParams<{ id: string }>();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ["requests", "detail", id], queryFn: () => api<RequestDetail>(`/leave/requests/${id}`) });
  const [action, setAction] = useState<null | "cancel" | "approve" | "reject" | "submit">(null);
  const [comment, setComment] = useState("");
  const fileRef = useRef<HTMLInputElement>(null);

  const act = useMutation({
    mutationFn: (a: "cancel" | "approve" | "reject" | "submit") => api(`/leave/requests/${id}/${a}`, { method: "POST", body: { version: q.data!.request.version, comment: comment || null } }),
    onSuccess: (_, a) => {
      toast.success({ cancel: "Request cancelled", approve: "Request approved", reject: "Request rejected", submit: "Request submitted" }[a]);
      setAction(null); setComment("");
      qc.invalidateQueries();
    },
    onError: (e) => {
      toast.error(errorMessage(e));
      if (e instanceof ApiError && (e.code === "STALE_DATA" || e.code === "ALREADY_DECIDED")) { setAction(null); q.refetch(); }
    },
  });

  const upload = useMutation({
    mutationFn: (file: File) => { const f = new FormData(); f.append("file", file); return api(`/leave/requests/${id}/documents`, { method: "POST", form: f }); },
    onSuccess: () => { toast.success("Document attached"); q.refetch(); },
    onError: (e) => toast.error(errorMessage(e)),
  });

  if (q.isLoading) return <Skeleton className="h-64 rounded-xl" />;
  if (q.isError) return <Card><ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} /></Card>;
  const { request: r, history, documents } = q.data!;
  const can = (a: string) => r.allowedActions.includes(a);

  return (
    <motion.div variants={fadeUp} initial="hidden" animate="show" className="space-y-5">
      <Link to="/leave/requests" className="inline-flex items-center gap-1 text-[13px] text-muted hover:text-fg"><ArrowLeft className="h-3.5 w-3.5" /> Back</Link>
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <div className="flex items-center gap-2"><TypeChip code={r.leaveType.code} color={r.leaveType.color} name={r.leaveType.name} /><StatusBadge status={r.status} /></div>
          <h1 className="mt-1.5 text-[22px] font-semibold tracking-tight">{fmtRange(r.startDate, r.endDate)}</h1>
          <p className="text-sm text-muted">{r.employee?.name} · {r.leaveType.name} · {fmtDays(r.chargeableDays)} chargeable day(s) · {portionLabel(r.startDate, r.endDate, r.startPortion, r.endPortion, r.hours)}</p>
          {r.status !== "DRAFT" && <ApprovalProgress r={r} className="mt-2" />}
        </div>
        <div className="flex flex-wrap gap-2">
          {can("SUBMIT") && <Button onClick={() => setAction("submit")}>Submit</Button>}
          {can("APPROVE") && <Button onClick={() => setAction("approve")}>Approve</Button>}
          {can("REJECT") && <Button variant="secondary" onClick={() => setAction("reject")}>Reject</Button>}
          {can("CANCEL") && <Button variant="secondary" onClick={() => setAction("cancel")}>Cancel request</Button>}
        </div>
      </div>

      <div className="grid gap-5 lg:grid-cols-3">
        <div className="space-y-5 lg:col-span-2">
          {(can("APPROVE") || r.status === "PENDING") && r.employee && <ReviewPanel requestId={r.id} />}
          <Card>
            <CardHeader title="Details" />
            <dl className="grid gap-x-6 gap-y-3 border-t border-border px-5 py-4 text-[13px] sm:grid-cols-2">
              <div><dt className="text-muted">Reason</dt><dd className="mt-0.5">{r.reasonRestricted ? <span className="inline-flex items-center gap-1 text-muted"><Lock className="h-3 w-3" /> Restricted (medical)</span> : r.reason ?? "—"}</dd></div>
              <div><dt className="text-muted">Charged per year</dt><dd className="mt-0.5 tabular-nums">{Object.entries(r.chargeBreakdown).map(([y, v]) => `${y}: ${fmtDays(v)}`).join(" · ") || "—"}</dd></div>
              <div><dt className="text-muted">Submitted</dt><dd className="mt-0.5">{fmtDate(r.submittedAt, "d MMM yyyy, HH:mm")}</dd></div>
              <div><dt className="text-muted">Decision</dt><dd className="mt-0.5">{r.decidedBy ? `${r.decidedBy}, ${fmtDate(r.decidedAt, "d MMM, HH:mm")}` : "—"}</dd></div>
              {r.decisionComment && <div className="sm:col-span-2"><dt className="text-muted">Approver comment</dt><dd className="mt-0.5">{r.decisionComment}</dd></div>}
              {r.cancellationReason && <div className="sm:col-span-2"><dt className="text-muted">Cancellation reason</dt><dd className="mt-0.5">{r.cancellationReason}</dd></div>}
            </dl>
          </Card>
        </div>
        <div className="space-y-5">
          <Card>
            <CardHeader title="Documents" action={can("UPLOAD_DOCUMENT") && (
              <>
                <input ref={fileRef} type="file" accept="application/pdf,image/png,image/jpeg" className="sr-only" aria-label="Choose document"
                  onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ""; }} />
                <Button size="sm" variant="secondary" loading={upload.isPending} onClick={() => fileRef.current?.click()}><Upload /> Attach</Button>
              </>
            )} />
            <ul className="border-t border-border">
              {documents.length === 0 && <li className="px-5 py-4 text-[13px] text-muted">No documents attached.</li>}
              {documents.map((d) => (
                <li key={d.id} className="flex items-center gap-2 border-b border-border px-5 py-2.5 text-[13px] last:border-0">
                  <Paperclip className="h-3.5 w-3.5 text-muted" /><span className="min-w-0 flex-1 truncate">{d.fileName}</span>
                  <span className="text-[11px] text-muted">{Math.ceil(d.sizeBytes / 1024)} KB</span>
                  <Button variant="ghost" size="icon" className="h-7 w-7" aria-label={`Download ${d.fileName}`}
                    onClick={() => download(`/leave/requests/${r.id}/documents/${d.id}`, d.fileName).catch((e) => toast.error(errorMessage(e)))}><Download /></Button>
                </li>
              ))}
            </ul>
          </Card>
          <Card>
            <CardHeader title="History" />
            <ol className="relative space-y-4 border-t border-border px-5 py-4">
              {history.map((h) => (
                <li key={h.id} className="relative pl-5 text-[13px]">
                  <span className="absolute left-0 top-1.5 h-2 w-2 rounded-full bg-primary" />
                  <p><span className="font-medium">{h.actor}</span> <span className="text-muted">{h.fromStatus.toLowerCase()} → {h.toStatus.toLowerCase()}</span></p>
                  {h.comment && <p className="mt-0.5 text-muted">“{h.comment}”</p>}
                  <p className="text-[11px] text-subtle">{fmtDate(h.at, "d MMM yyyy, HH:mm")}</p>
                </li>
              ))}
            </ol>
          </Card>
        </div>
      </div>

      <ConfirmDialog open={action !== null} onOpenChange={(o) => !o && setAction(null)}
        title={{ cancel: "Cancel this request?", approve: "Approve this request?", reject: "Reject this request?", submit: "Submit this draft?" }[action ?? "cancel"]}
        description={action === "approve" ? "Policy checks and balances are re-validated on the server before approval." : action === "reject" ? "A reason is required and is shared with the employee." : undefined}
        confirmLabel={{ cancel: "Cancel request", approve: "Approve", reject: "Reject", submit: "Submit" }[action ?? "cancel"]}
        tone={action === "reject" || action === "cancel" ? "danger" : "primary"} loading={act.isPending}
        onConfirm={() => { if (action === "reject" && !comment.trim()) { toast.error("Enter a reason for rejection"); return; } act.mutate(action!); }}>
        {action !== "submit" && (
          <div className="space-y-1.5">
            <label htmlFor="comment" className="text-[13px] font-medium">{action === "reject" ? "Reason (required)" : "Comment (optional)"}</label>
            <Textarea id="comment" value={comment} onChange={(e) => setComment(e.target.value)} maxLength={1000} />
          </div>
        )}
      </ConfirmDialog>
    </motion.div>
  );
}
