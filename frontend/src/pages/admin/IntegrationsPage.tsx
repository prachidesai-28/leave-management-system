import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { KeyRound, Mail, Plug, PlugZap, Plus } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { fmtDate } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, EmptyState, Field, Input, NativeSelect, PageHeader, Switch } from "@/components/ui/primitives";
import { Dialog } from "@/components/ui/dialog";

interface ConnectorType { type: string; displayName: string; description: string; outbound: boolean; inbound: boolean }
interface Integration { id: string; connectorType: string; name: string; baseUrl: string | null; enabled: boolean; credentialConfigured: boolean; timeoutMs: number;
  maxRetries: number; rateLimitPerMinute: number; lastTestStatus: string | null; lastTestAt: string | null; lastError: string | null; version: number; webhookPath: string | null }

/** SMTP email status (settings live on the server) and a test message to the admin's own address. */
function EmailCard() {
  const status = useQuery({ queryKey: ["email-status"], queryFn: () => api<{ configured: boolean; sender: string | null }>("/notifications/email") });
  const send = useMutation({
    mutationFn: () => api<{ sent: boolean; to: string }>("/notifications/email/test", { method: "POST" }),
    onSuccess: (r) => toast.success(`Test email sent to ${r.to}`),
    onError: (e) => toast.error(errorMessage(e)),
  });
  const on = status.data?.configured;
  return (
    <Card className="mb-4">
      <CardHeader title="Email notifications" description={on ? `Sending as ${status.data?.sender}` : "Not configured. Set SMTP_HOST, SMTP_USERNAME, SMTP_PASSWORD and MAIL_FROM on the server; emails are only logged until then."}
        action={<Badge tone={on ? "success" : "neutral"}>{on ? "on" : "off"}</Badge>} />
      <div className="flex gap-2 border-t border-border px-5 py-3">
        <Button size="sm" variant="secondary" disabled={!on} loading={send.isPending} onClick={() => send.mutate()}><Mail /> Send test email</Button>
      </div>
    </Card>
  );
}

export function IntegrationsPage() {
  const qc = useQueryClient();
  const types = useQuery({ queryKey: ["connector-types"], queryFn: () => api<ConnectorType[]>("/integrations/connector-types") });
  const list = useQuery({ queryKey: ["integrations"], queryFn: () => api<Integration[]>("/integrations") });
  const [form, setForm] = useState<null | { id?: string; connectorType: string; name: string; baseUrl: string; enabled: boolean; credential: string; timeoutMs: number; version?: number }>(null);
  const save = useMutation({
    mutationFn: () => form!.id ? api(`/integrations/${form!.id}`, { method: "PUT", body: { ...form, credential: form!.credential || null } })
      : api("/integrations", { method: "POST", body: { ...form, credential: form!.credential || null } }),
    onSuccess: () => { toast.success("Connector saved"); setForm(null); qc.invalidateQueries({ queryKey: ["integrations"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const test = useMutation({
    mutationFn: (id: string) => api<{ success: boolean; message: string }>(`/integrations/${id}/test`, { method: "POST" }),
    onSuccess: (r) => { (r.success ? toast.success : toast.error)(r.message); qc.invalidateQueries({ queryKey: ["integrations"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const type = types.data?.find((t) => t.type === form?.connectorType);
  return (
    <>
      <PageHeader title="Integrations" description="Trusted connector types with encrypted credentials, allowlisted HTTPS destinations and signed webhooks."
        actions={<Button onClick={() => setForm({ connectorType: types.data?.[0]?.type ?? "", name: "", baseUrl: "", enabled: false, credential: "", timeoutMs: 5000 })}><Plus /> Add connector</Button>} />
      <EmailCard />
      {list.data?.length === 0 ? <Card><EmptyState icon={<Plug />} title="No connectors configured" description="Add the test webhook connector to try the framework." /></Card> : (
        <div className="grid gap-4 lg:grid-cols-2">{list.data?.map((i) => (
          <Card key={i.id}>
            <CardHeader title={i.name} description={types.data?.find((t) => t.type === i.connectorType)?.displayName}
              action={<Badge tone={i.enabled ? "success" : "neutral"}>{i.enabled ? "enabled" : "disabled"}</Badge>} />
            <div className="space-y-1.5 border-t border-border px-5 py-3 text-[12.5px]">
              {i.baseUrl && <p><span className="text-muted">Destination:</span> <span className="font-mono">{i.baseUrl}</span></p>}
              {i.webhookPath && <p><span className="text-muted">Webhook URL:</span> <span className="font-mono">{i.webhookPath}</span></p>}
              <p className="flex items-center gap-1"><KeyRound className="h-3 w-3" /> {i.credentialConfigured ? "Secret stored (encrypted)" : "No secret"}</p>
              <p><span className="text-muted">Last test:</span> {i.lastTestStatus ? `${i.lastTestStatus.toLowerCase()} ${fmtDate(i.lastTestAt, "d MMM, HH:mm")}` : "never"}{i.lastError && <span className="text-danger"> — {i.lastError}</span>}</p>
            </div>
            <div className="flex gap-2 border-t border-border px-5 py-3">
              <Button size="sm" variant="secondary" loading={test.isPending && test.variables === i.id} onClick={() => test.mutate(i.id)}><PlugZap /> Test</Button>
              <Button size="sm" variant="ghost" onClick={() => setForm({ id: i.id, connectorType: i.connectorType, name: i.name, baseUrl: i.baseUrl ?? "", enabled: i.enabled, credential: "", timeoutMs: i.timeoutMs, version: i.version })}>Edit</Button>
            </div>
          </Card>
        ))}</div>
      )}
      <Dialog open={!!form} onOpenChange={(o) => !o && setForm(null)} title={form?.id ? "Edit connector" : "Add connector"} description={type?.description}
        footer={<Button loading={save.isPending} onClick={() => save.mutate()}>Save</Button>}>
        {form && <div className="grid gap-3">
          {!form.id && <Field label="Connector type" htmlFor="ct"><NativeSelect id="ct" value={form.connectorType} onChange={(e) => setForm({ ...form, connectorType: e.target.value })}>
            {types.data?.map((t) => <option key={t.type} value={t.type}>{t.displayName}</option>)}</NativeSelect></Field>}
          <Field label="Name" htmlFor="cn"><Input id="cn" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} /></Field>
          {type?.outbound && <Field label="Destination URL" htmlFor="cu" hint="HTTPS only; host must be on the approved list."><Input id="cu" value={form.baseUrl} onChange={(e) => setForm({ ...form, baseUrl: e.target.value })} /></Field>}
          <Field label={type?.inbound ? "Signing secret" : "Credential / signing secret"} htmlFor="cs" hint={form.id ? "Leave blank to keep the stored secret." : undefined}>
            <Input id="cs" type="password" autoComplete="off" value={form.credential} onChange={(e) => setForm({ ...form, credential: e.target.value })} /></Field>
          <Field label="Timeout (ms)" htmlFor="ctm"><Input id="ctm" type="number" value={form.timeoutMs} onChange={(e) => setForm({ ...form, timeoutMs: Number(e.target.value) })} /></Field>
          <label className="flex items-center justify-between text-[13px]">Enabled <Switch checked={form.enabled} onCheckedChange={(v) => setForm({ ...form, enabled: v })} /></label>
        </div>}
      </Dialog>
    </>
  );
}
