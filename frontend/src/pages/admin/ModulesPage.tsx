import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { Blocks, RotateCcw } from "lucide-react";
import { api, ApiError, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { fmtDate } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, ErrorState, PageHeader, Skeleton } from "@/components/ui/primitives";
import { ConfirmDialog } from "@/components/ui/dialog";

interface ModuleView { id: string; name: string; version: string; apiVersion: string; kind: string; status: string; description: string; failureReason: string | null;
  installedAt: string | null; activatedAt: string | null; dependencies: { moduleId: string; versionRange: string }[]; dependents: string[];
  permissions: { code: string; description: string; sensitive: boolean }[]; publishedEvents: string[]; consumedEvents: string[]; health: { status: string; detail: string | null } | null }
interface Delivery { id: string; eventType: string; consumerId: string; status: string; attempts: number; lastError: string | null; occurredAt: string }

const statusTone = { ACTIVE: "success", INACTIVE: "neutral", FAILED: "danger", PLANNED: "neutral" } as const;

export function ModulesPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ["modules"], queryFn: () => api<ModuleView[]>("/platform/modules"), enabled: can("module.manage") });
  const deliveries = useQuery({ queryKey: ["deliveries"], queryFn: () => api<Delivery[]>("/platform/events/deliveries"), enabled: can("platform.health.read") });
  const [pending, setPending] = useState<{ m: ModuleView; action: "activate" | "deactivate" } | null>(null);
  const act = useMutation({
    mutationFn: () => api(`/platform/modules/${pending!.m.id}/${pending!.action}`, { method: "POST" }),
    onSuccess: () => { toast.success(`Module ${pending!.action}d`); setPending(null); qc.invalidateQueries(); },
    onError: (e) => {
      const d = e instanceof ApiError ? (e.body.details?.dependents ?? e.body.details?.problems) : undefined;
      toast.error(errorMessage(e) + (Array.isArray(d) ? `: ${d.join(", ")}` : ""));
      setPending(null);
    },
  });
  const retry = useMutation({ mutationFn: (id: string) => api(`/platform/events/deliveries/${id}/retry`, { method: "POST" }), onSuccess: () => qc.invalidateQueries({ queryKey: ["deliveries"] }) });
  const installed = q.data?.filter((m) => m.kind !== "PLANNED") ?? [];
  const planned = q.data?.filter((m) => m.kind === "PLANNED") ?? [];
  const problems = deliveries.data?.filter((d) => d.status === "DEAD" || d.status === "FAILED") ?? [];

  return (
    <>
      <PageHeader title="Modules" description="Installed module packages, dependencies, permissions and event contracts. Deactivating a module never deletes its data." />
      {q.isLoading ? <Skeleton className="h-64 rounded-xl" /> : q.isError ? <Card><ErrorState message={errorMessage(q.error)} /></Card> : (
        <div className="grid gap-4 lg:grid-cols-2">
          {installed.map((m) => (
            <Card key={m.id} className="flex flex-col">
              <CardHeader title={<span className="flex items-center gap-2">{m.name} <span className="font-mono text-[11.5px] font-normal text-muted">{m.id}@{m.version}</span></span>}
                description={m.description}
                action={<Badge tone={statusTone[m.status as keyof typeof statusTone]}>{m.status.toLowerCase()}</Badge>} />
              <div className="flex-1 space-y-2 border-t border-border px-5 py-3 text-[12.5px]">
                <p><span className="text-muted">Kind:</span> {m.kind.toLowerCase()} · <span className="text-muted">API:</span> {m.apiVersion}
                  {m.health && <> · <span className="text-muted">Health:</span> <span className={m.health.status === "UP" ? "text-success" : "text-warning"}>{m.health.status}</span>{m.health.detail && ` (${m.health.detail})`}</>}</p>
                {m.dependencies.length > 0 && <p><span className="text-muted">Requires:</span> {m.dependencies.map((d) => `${d.moduleId} ${d.versionRange}`).join(", ")}</p>}
                {m.dependents.length > 0 && <p><span className="text-muted">Used by:</span> {m.dependents.join(", ")}</p>}
                {m.publishedEvents.length > 0 && <p><span className="text-muted">Publishes:</span> <span className="font-mono">{m.publishedEvents.join(", ")}</span></p>}
                {m.consumedEvents.length > 0 && <p><span className="text-muted">Consumes:</span> <span className="font-mono">{m.consumedEvents.join(", ")}</span></p>}
                <p><span className="text-muted">Permissions:</span> {m.permissions.length} {m.permissions.some((p) => p.sensitive) && <Badge tone="warning">includes sensitive</Badge>}</p>
                {m.failureReason && <p className="text-danger">{m.failureReason}</p>}
                {m.activatedAt && <p className="text-subtle">Activated {fmtDate(m.activatedAt, "d MMM yyyy, HH:mm")}</p>}
              </div>
              {m.kind !== "CORE" && can("module.manage") && (
                <div className="border-t border-border px-5 py-3">
                  {m.status === "ACTIVE"
                    ? <Button size="sm" variant="secondary" onClick={() => setPending({ m, action: "deactivate" })}>Deactivate</Button>
                    : <Button size="sm" onClick={() => setPending({ m, action: "activate" })}>Activate</Button>}
                </div>
              )}
            </Card>
          ))}
        </div>
      )}
      {planned.length > 0 && (
        <Card className="mt-6">
          <CardHeader title="Planned modules" description="Roadmap only — no package is installed, so these cannot be activated." />
          <div className="grid gap-px border-t border-border bg-border sm:grid-cols-2 lg:grid-cols-3">
            {planned.map((m) => <div key={m.id} className="bg-surface px-5 py-3"><p className="flex items-center gap-1.5 text-[13px] font-medium"><Blocks className="h-3.5 w-3.5 text-subtle" />{m.name}</p><p className="text-[12px] text-muted">{m.description}</p></div>)}
          </div>
        </Card>
      )}
      {can("platform.health.read") && (
        <Card className="mt-6">
          <CardHeader title="Event delivery" description={`${deliveries.data?.length ?? 0} recent deliveries · ${problems.length} failed or dead-lettered`} />
          <ul className="divide-y divide-border border-t border-border text-[12.5px]">
            {(deliveries.data ?? []).slice(0, 15).map((d) => (
              <li key={d.id} className="flex items-center gap-3 px-5 py-2">
                <Badge tone={d.status === "DELIVERED" ? "success" : d.status === "DEAD" ? "danger" : d.status === "PENDING" ? "neutral" : "warning"}>{d.status.toLowerCase()}</Badge>
                <span className="font-mono">{d.eventType}</span><span className="text-muted">→ {d.consumerId}</span>
                <span className="ml-auto text-subtle">{d.attempts} attempt(s)</span>
                {(d.status === "DEAD" || d.status === "FAILED") && can("module.manage") && <Button size="sm" variant="ghost" onClick={() => retry.mutate(d.id)}><RotateCcw /> Retry</Button>}
              </li>
            ))}
          </ul>
        </Card>
      )}
      <ConfirmDialog open={!!pending} onOpenChange={(o) => !o && setPending(null)} loading={act.isPending} onConfirm={() => act.mutate()}
        title={`${pending?.action === "activate" ? "Activate" : "Deactivate"} ${pending?.m.name}?`} confirmLabel={pending?.action === "activate" ? "Activate" : "Deactivate"}
        tone={pending?.action === "deactivate" ? "danger" : "primary"}
        description={pending?.action === "deactivate" ? "Its pages, APIs and AI tools become unavailable and its events are held. Data is kept." : "Dependencies and configuration are validated first."} />
    </>
  );
}
