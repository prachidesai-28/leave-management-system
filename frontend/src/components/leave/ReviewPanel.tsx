import { useQuery } from "@tanstack/react-query";
import { AlertTriangle, BadgeCheck, Users } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { Review } from "@/lib/types";
import { fmtDate, fmtDays } from "@/lib/utils";
import { Badge, Card, CardHeader, ErrorState, Skeleton } from "../ui/primitives";
import { ChecksList } from "./ApplyLeaveDialog";
import { AiApprovalSummary } from "../ai/AiApprovalSummary";

/** Deterministic review packet (works without AI), with an optional AI narrative on top. */
export function ReviewPanel({ requestId }: { requestId: string }) {
  const q = useQuery({ queryKey: ["review", requestId], queryFn: () => api<Review>(`/leave/requests/${requestId}/review`) });
  if (q.isLoading) return <Skeleton className="h-48 rounded-xl" />;
  if (q.isError) return <Card><ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} /></Card>;
  const r = q.data!;
  const conflicts = r.staffing.filter((s) => s.conflict);
  return (
    <Card>
      <CardHeader title="Review summary" description="Computed by the leave engine at this moment"
        action={<Badge tone={r.outcome.startsWith("All") ? "success" : "danger"}><BadgeCheck className="h-3 w-3" /> {r.outcome}</Badge>} />
      <div className="grid gap-5 border-t border-border px-5 py-4 sm:grid-cols-2">
        <div>
          <p className="mb-2 text-[12px] font-medium text-muted">Policy checks{r.policyVersion ? ` (policy v${r.policyVersion})` : ""}</p>
          <ChecksList checks={r.checks} />
        </div>
        <div className="space-y-4 text-[13px]">
          <div>
            <p className="mb-1 text-[12px] font-medium text-muted">Balance</p>
            {r.balances.map((b) => (
              <p key={b.year} className="tabular-nums">{b.year}: {fmtDays(b.availableBefore)} available → <span className={b.availableAfter < 0 ? "text-danger" : ""}>{fmtDays(b.availableAfter)}</span> after</p>
            ))}
          </div>
          <div>
            <p className="mb-1 flex items-center gap-1 text-[12px] font-medium text-muted"><Users className="h-3.5 w-3.5" /> Team coverage</p>
            {r.staffing.length === 0 ? <p className="text-muted">No overlapping absences in the department.</p> : (
              <ul className="space-y-1">
                {r.staffing.slice(0, 4).map((s) => (
                  <li key={s.date + s.groupId} className={s.conflict ? "text-danger" : "text-muted"}>
                    {s.conflict && <AlertTriangle className="mr-1 inline h-3 w-3" />}{fmtDate(s.date, "EEE d MMM")}: {s.explanation}
                  </li>
                ))}
              </ul>
            )}
            {conflicts.length > 0 && <p className="mt-1 text-[12px] text-muted">Configured threshold: {conflicts[0]!.thresholdPercent}% absent</p>}
          </div>
          {r.missingInformation.length > 0 && (
            <div>
              <p className="mb-1 text-[12px] font-medium text-muted">Missing information</p>
              <ul className="list-disc pl-4 text-muted">{r.missingInformation.map((m) => <li key={m}>{m}</li>)}</ul>
            </div>
          )}
          {Object.keys(r.approvedDaysThisYear).length > 0 && (
            <p className="text-[12px] text-muted">Approved this year: {Object.entries(r.approvedDaysThisYear).map(([k, v]) => `${k} ${fmtDays(v)}`).join(" · ")}</p>
          )}
        </div>
      </div>
      {r.canDecide && <AiApprovalSummary requestId={requestId} />}
    </Card>
  );
}
