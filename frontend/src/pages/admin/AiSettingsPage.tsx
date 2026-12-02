import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { CheckCircle2, KeyRound, List, PlugZap, ShieldCheck, XCircle } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton, Switch } from "@/components/ui/primitives";

interface Preset { id: string; label: string; defaultModel: string; needsBaseUrl: boolean; keyHint: string }
interface Config {
  provider: string; model: string; baseUrl: string | null; apiKeyConfigured: boolean; enabled: boolean; features: Record<string, boolean>;
  maxOutputTokens: number; dailyTokenBudget: number; requestsPerMinutePerUser: number; timeoutMs: number;
  allowEmployeeDataToProvider: boolean; conversationRetentionDays: number; version: number; providers: Preset[];
  canManageProvider: boolean; canManageFeatures: boolean;
}
interface Usage {
  days: number; requests: number; inputTokens: number; outputTokens: number; tokensToday: number; dailyTokenBudget: number;
  avgLatencyMs: number | null; p95LatencyMs: number | null; byStatus: Record<string, number>; byFeature: Record<string, number>;
  daily: { day: string; requests: number; tokens: number; non_ok: number }[];
  recentErrors: { created_at: string; feature: string; provider: string; status: string; error_code: string }[];
}

const FEATURE_LABELS: Record<string, string> = {
  COPILOT: "HR Copilot chat", POLICY_QA: "Policy assistant", APPROVAL_ASSISTANT: "Approval assistant", REPORTS: "Report generation",
  EXCEPTION_SUMMARY: "Exception summaries", ACTIONS: "Prepared actions (confirm-first)", BRIEFINGS: "Briefings", NAVIGATION: "Natural-language navigation",
};

function ProviderCard({ c }: { c: Config }) {
  const qc = useQueryClient();
  const [provider, setProvider] = useState(c.provider);
  const [model, setModel] = useState(c.model);
  const [baseUrl, setBaseUrl] = useState(c.baseUrl ?? "");
  const [apiKey, setApiKey] = useState("");
  useEffect(() => { setProvider(c.provider); setModel(c.model); setBaseUrl(c.baseUrl ?? ""); }, [c.provider, c.model, c.baseUrl]);
  const preset = c.providers.find((p) => p.id === provider);

  const save = useMutation({
    mutationFn: (clearApiKey: boolean) => api<Config>("/ai/config/provider", { method: "PUT", body: { provider, model, baseUrl: baseUrl || null, apiKey: apiKey || null, clearApiKey, version: c.version } }),
    onSuccess: () => { setApiKey(""); toast.success("AI provider saved"); qc.invalidateQueries({ queryKey: ["ai"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const test = useMutation({
    mutationFn: () => api<{ success: boolean; message: string; latencyMs: number }>("/ai/config/test", { method: "POST" }),
    onSuccess: (r) => (r.success ? toast.success(`${r.message} · ${r.latencyMs} ms`) : toast.error(r.message)),
    onError: (e) => toast.error(errorMessage(e)),
  });
  const models = useMutation({
    mutationFn: () => api<{ success: boolean; models: string[]; message: string }>("/ai/config/models"),
    onSuccess: (r) => (r.success ? toast.success(`${r.message}. Pick one in the Model field, then save.`) : toast.error(r.message)),
    onError: (e) => toast.error(errorMessage(e)),
  });
  const modelOptions = provider === c.provider ? models.data?.models ?? [] : [];
  const disabled = !c.canManageProvider;

  return (
    <Card>
      <CardHeader title="AI provider" description="Choose a provider and enter its API key. Keys are encrypted at rest and never shown again."
        action={c.apiKeyConfigured ? <Badge tone="success"><KeyRound className="h-3 w-3" /> Key configured</Badge> : <Badge tone="warning">No key</Badge>} />
      <div className="grid gap-4 border-t border-border px-5 py-4 sm:grid-cols-2">
        {disabled && <p className="text-[12.5px] text-muted sm:col-span-2">Only platform administrators can change the provider or API key.</p>}
        <Field label="Provider" htmlFor="provider">
          <NativeSelect id="provider" value={provider} disabled={disabled}
            onChange={(e) => { setProvider(e.target.value); setModel(c.providers.find((p) => p.id === e.target.value)?.defaultModel ?? ""); }}>
            <option value="NONE">None — deterministic assistant only</option>
            {c.providers.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
          </NativeSelect>
        </Field>
        {provider !== "NONE" && (
          <Field label="Model" htmlFor="model" hint={modelOptions.length ? "Models your key can use. Pick one, then save." : "Exact model identifier. Save your key, then use Load models to see what it can use."}>
            {modelOptions.length ? (
              <NativeSelect id="model" value={model} disabled={disabled} onChange={(e) => setModel(e.target.value)}>
                {!modelOptions.includes(model) && <option value={model}>{model} (not available for this key)</option>}
                {modelOptions.map((m) => <option key={m} value={m}>{m}</option>)}
              </NativeSelect>
            ) : (
              <Input id="model" value={model} disabled={disabled} onChange={(e) => setModel(e.target.value)} />
            )}
          </Field>
        )}
        {preset?.needsBaseUrl && (
          <Field label="Base URL" htmlFor="baseUrl" hint="HTTPS only; the host must be on the platform's approved destination list." className="sm:col-span-2">
            <Input id="baseUrl" value={baseUrl} disabled={disabled} placeholder="https://api.example.com/v1" onChange={(e) => setBaseUrl(e.target.value)} />
          </Field>
        )}
        {provider !== "NONE" && (
          <Field label="API key" htmlFor="apiKey" className="sm:col-span-2"
            hint={c.apiKeyConfigured && provider === c.provider ? "Leave blank to keep the stored key. Enter a new one to replace it." : preset?.keyHint}>
            <Input id="apiKey" type="password" autoComplete="off" value={apiKey} disabled={disabled} placeholder={c.apiKeyConfigured && provider === c.provider ? "••••••••••••" : "Paste key"}
              onChange={(e) => setApiKey(e.target.value)} />
          </Field>
        )}
      </div>
      {!disabled && (
        <div className="flex flex-wrap gap-2 border-t border-border px-5 py-3">
          <Button loading={save.isPending} onClick={() => save.mutate(false)}>Save provider</Button>
          <Button variant="secondary" loading={test.isPending} disabled={provider !== c.provider} onClick={() => test.mutate()}><PlugZap /> Test connection</Button>
          <Button variant="secondary" loading={models.isPending} disabled={provider !== c.provider || !c.apiKeyConfigured} onClick={() => models.mutate()}><List /> Load models</Button>
          {c.apiKeyConfigured && <Button variant="ghost" onClick={() => { if (window.confirm("Remove the stored API key? AI features fall back to deterministic mode.")) save.mutate(true); }}>Remove key</Button>}
        </div>
      )}
    </Card>
  );
}

function FeaturesCard({ c }: { c: Config }) {
  const qc = useQueryClient();
  const [draft, setDraft] = useState(c);
  useEffect(() => setDraft(c), [c]);
  const save = useMutation({
    mutationFn: () => api<Config>("/ai/config/features", { method: "PUT", body: {
      enabled: draft.enabled, features: draft.features, maxOutputTokens: draft.maxOutputTokens, dailyTokenBudget: draft.dailyTokenBudget,
      requestsPerMinutePerUser: draft.requestsPerMinutePerUser, timeoutMs: draft.timeoutMs, allowEmployeeDataToProvider: draft.allowEmployeeDataToProvider,
      conversationRetentionDays: draft.conversationRetentionDays, version: c.version } }),
    onSuccess: () => { toast.success("AI settings saved"); qc.invalidateQueries({ queryKey: ["ai"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const disabled = !c.canManageFeatures;
  const num = (k: keyof Config) => (e: React.ChangeEvent<HTMLInputElement>) => setDraft({ ...draft, [k]: Number(e.target.value) });
  return (
    <Card>
      <CardHeader title="Features, limits & privacy" description="Disabled features fall back to deterministic behaviour; core leave workflows never depend on AI." />
      <div className="space-y-5 border-t border-border px-5 py-4">
        <label className="flex items-center justify-between gap-3 text-[13.5px] font-medium">AI assistant enabled
          <Switch checked={draft.enabled} disabled={disabled} onCheckedChange={(v) => setDraft({ ...draft, enabled: v })} /></label>
        <div className="grid gap-2 sm:grid-cols-2">
          {Object.entries(draft.features).map(([k, v]) => (
            <label key={k} className="flex items-center justify-between gap-3 rounded-lg border border-border px-3 py-2 text-[13px]">
              {FEATURE_LABELS[k] ?? k}
              <Switch checked={v} disabled={disabled} onCheckedChange={(on) => setDraft({ ...draft, features: { ...draft.features, [k]: on } })} />
            </label>
          ))}
        </div>
        <div className="grid gap-4 sm:grid-cols-3">
          <Field label="Max output tokens" htmlFor="mot"><Input id="mot" type="number" disabled={disabled} value={draft.maxOutputTokens} onChange={num("maxOutputTokens")} /></Field>
          <Field label="Daily token budget" htmlFor="dtb"><Input id="dtb" type="number" disabled={disabled} value={draft.dailyTokenBudget} onChange={num("dailyTokenBudget")} /></Field>
          <Field label="Requests / minute / user" htmlFor="rpm"><Input id="rpm" type="number" disabled={disabled} value={draft.requestsPerMinutePerUser} onChange={num("requestsPerMinutePerUser")} /></Field>
          <Field label="Timeout (ms)" htmlFor="to"><Input id="to" type="number" disabled={disabled} value={draft.timeoutMs} onChange={num("timeoutMs")} /></Field>
          <Field label="Conversation retention (days)" htmlFor="ret"><Input id="ret" type="number" disabled={disabled} value={draft.conversationRetentionDays} onChange={num("conversationRetentionDays")} /></Field>
        </div>
        <label className="flex items-start justify-between gap-4 rounded-lg border border-border px-3 py-3 text-[13px]">
          <span><span className="flex items-center gap-1.5 font-medium"><ShieldCheck className="h-4 w-4 text-success" /> Send employee names to the provider</span>
            <span className="mt-0.5 block text-muted">Off: names, emails and codes are replaced with placeholders before leaving the platform and restored only in your browser's answer. Medical reasons and documents are never sent.</span></span>
          <Switch checked={draft.allowEmployeeDataToProvider} disabled={disabled} onCheckedChange={(v) => setDraft({ ...draft, allowEmployeeDataToProvider: v })} />
        </label>
      </div>
      {!disabled && <div className="border-t border-border px-5 py-3"><Button loading={save.isPending} onClick={() => save.mutate()}>Save settings</Button></div>}
    </Card>
  );
}

function UsageCard() {
  const q = useQuery({ queryKey: ["ai", "usage"], queryFn: () => api<Usage>("/ai/usage?days=14") });
  if (q.isLoading) return <Skeleton className="h-64 rounded-xl" />;
  if (q.isError) return null;
  const u = q.data!;
  const ok = u.byStatus.OK ?? 0;
  return (
    <Card>
      <CardHeader title="Usage & health (14 days)" description="Metadata only — prompts and answers are not stored in usage records." />
      <div className="grid gap-px border-y border-border bg-border sm:grid-cols-4">
        {[["Requests", u.requests], ["Tokens today", `${u.tokensToday.toLocaleString()} / ${u.dailyTokenBudget.toLocaleString()}`],
          ["Avg latency", u.avgLatencyMs ? `${Math.round(u.avgLatencyMs)} ms` : "—"], ["Success rate", u.requests ? `${Math.round((ok / u.requests) * 100)}%` : "—"]].map(([k, v]) => (
          <div key={k as string} className="bg-surface px-5 py-3"><p className="text-[18px] font-semibold tabular-nums">{v}</p><p className="text-[12px] text-muted">{k}</p></div>
        ))}
      </div>
      <div className="h-48 px-3 py-3">
        <ResponsiveContainer>
          <BarChart data={u.daily}>
            <CartesianGrid strokeDasharray="3 3" stroke="var(--border)" vertical={false} />
            <XAxis dataKey="day" tick={{ fontSize: 11, fill: "var(--muted)" }} tickLine={false} axisLine={false} />
            <YAxis tick={{ fontSize: 11, fill: "var(--muted)" }} tickLine={false} axisLine={false} width={30} />
            <Tooltip contentStyle={{ background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 8, fontSize: 12 }} />
            <Bar dataKey="requests" fill="var(--primary)" radius={[4, 4, 0, 0]} />
            <Bar dataKey="non_ok" fill="var(--danger)" radius={[4, 4, 0, 0]} name="not OK" />
          </BarChart>
        </ResponsiveContainer>
      </div>
      <div className="flex flex-wrap gap-2 border-t border-border px-5 py-3 text-[12px]">
        {Object.entries(u.byStatus).map(([k, v]) => <Badge key={k} tone={k === "OK" ? "success" : k === "FALLBACK" ? "neutral" : "warning"}>{k}: {v}</Badge>)}
      </div>
      {u.recentErrors.length > 0 && (
        <ul className="border-t border-border px-5 py-3 text-[12px] text-muted">
          {u.recentErrors.slice(0, 5).map((e, i) => <li key={i} className="flex items-center gap-1.5"><XCircle className="h-3 w-3 text-danger" /> {e.created_at.slice(0, 16)} · {e.feature} · {e.provider} · {e.status} {e.error_code ?? ""}</li>)}
        </ul>
      )}
    </Card>
  );
}

export function AiSettingsPage() {
  const { can } = useAuth();
  const q = useQuery({ queryKey: ["ai", "config"], queryFn: () => api<Config>("/ai/config") });
  return (
    <>
      <PageHeader title="AI settings" description="Provider credentials, feature switches, limits, privacy and usage."
        actions={q.data && (q.data.provider !== "NONE" && q.data.apiKeyConfigured
          ? <Badge tone="success"><CheckCircle2 className="h-3 w-3" /> {q.data.provider} active</Badge>
          : <Badge tone="neutral">Deterministic mode</Badge>)} />
      {q.isLoading ? <Skeleton className="h-72 rounded-xl" /> : q.isError ? <Card><ErrorState message={errorMessage(q.error)} onRetry={() => q.refetch()} /></Card> : (
        <div className="grid gap-5 xl:grid-cols-2">
          <div className="space-y-5"><ProviderCard c={q.data!} /><FeaturesCard c={q.data!} /></div>
          {can("ai.usage.read") && <div><UsageCard /></div>}
        </div>
      )}
    </>
  );
}
