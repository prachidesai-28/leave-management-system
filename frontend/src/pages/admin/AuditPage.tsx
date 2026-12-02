import { useState } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { ChevronLeft, ChevronRight, ScrollText } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { Page } from "@/lib/types";
import { fmtDate } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, EmptyState, ErrorState, Input, NativeSelect, PageHeader, Skeleton } from "@/components/ui/primitives";

interface Entry { id: string; actorUserId: string | null; actorType: string; action: string; resourceType: string | null; resourceId: string | null; details: Record<string, unknown>; correlationId: string; createdAt: string }

export function AuditPage() {
  const [action, setAction] = useState("");
  const [actorType, setActorType] = useState("");
  const [page, setPage] = useState(0);
  const q = useQuery({
    queryKey: ["audit", action, actorType, page],
    queryFn: () => api<Page<Entry>>(`/audit?page=${page}&size=30${action ? `&action=${encodeURIComponent(action)}` : ""}${actorType ? `&actorType=${actorType}` : ""}`),
    placeholderData: keepPreviousData,
  });
  return (
    <>
      <PageHeader title="Audit log" description="Append-only record of sign-ins, changes, decisions and AI-assisted actions (last 90 days by default)." />
      <Card>
        <div className="flex flex-wrap gap-3 border-b border-border px-5 py-3">
          <Input aria-label="Action prefix" className="w-56" placeholder="Action prefix, e.g. leave." value={action} onChange={(e) => { setAction(e.target.value); setPage(0); }} />
          <NativeSelect aria-label="Actor type" className="w-40" value={actorType} onChange={(e) => { setActorType(e.target.value); setPage(0); }}>
            <option value="">All actors</option><option value="USER">User</option><option value="AI_ASSISTED">AI-assisted</option><option value="SYSTEM">System</option></NativeSelect>
        </div>
        {q.isLoading ? <Skeleton className="m-5 h-64" /> : q.isError ? <ErrorState message={errorMessage(q.error)} /> : q.data!.items.length === 0 ? <EmptyState icon={<ScrollText />} title="No entries" /> : (
          <div className="overflow-x-auto"><table className="w-full min-w-[760px] text-left text-[12.5px]">
            <thead><tr className="border-b border-border text-[12px] text-muted"><th className="px-5 py-2 font-medium">When</th><th className="font-medium">Action</th><th className="font-medium">Actor</th><th className="font-medium">Resource</th><th className="px-5 font-medium">Details</th></tr></thead>
            <tbody>{q.data!.items.map((e) => (
              <tr key={e.id} className="border-b border-border align-top last:border-0">
                <td className="whitespace-nowrap px-5 py-2 text-muted">{fmtDate(e.createdAt, "d MMM, HH:mm:ss")}</td>
                <td className="py-2 font-mono">{e.action}</td>
                <td className="py-2"><Badge tone={e.actorType === "AI_ASSISTED" ? "primary" : e.actorType === "SYSTEM" ? "neutral" : "success"}>{e.actorType.toLowerCase()}</Badge></td>
                <td className="py-2 text-muted">{e.resourceType}{e.resourceId && <span className="block font-mono text-[11px]">{e.resourceId.slice(0, 13)}</span>}</td>
                <td className="px-5 py-2 font-mono text-[11px] text-muted">{Object.entries(e.details ?? {}).map(([k, v]) => `${k}=${typeof v === "object" ? JSON.stringify(v) : String(v)}`).join("  ")}</td>
              </tr>
            ))}</tbody>
          </table></div>
        )}
        {q.data && q.data.totalPages > 1 && (
          <div className="flex items-center justify-end gap-2 border-t border-border px-5 py-2.5">
            <span className="text-[12px] text-muted">Page {page + 1} of {q.data.totalPages}</span>
            <Button variant="secondary" size="icon" className="h-8 w-8" disabled={page === 0} onClick={() => setPage(page - 1)} aria-label="Previous page"><ChevronLeft /></Button>
            <Button variant="secondary" size="icon" className="h-8 w-8" disabled={page + 1 >= q.data.totalPages} onClick={() => setPage(page + 1)} aria-label="Next page"><ChevronRight /></Button>
          </div>
        )}
      </Card>
    </>
  );
}
