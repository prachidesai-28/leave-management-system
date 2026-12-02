import { useMemo, useState } from "react";
import { useSearchParams } from "react-router";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { toast } from "sonner";
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { Download, FileBarChart } from "lucide-react";
import { api, download, errorMessage } from "@/lib/api";
import type { LeaveTypeView, ReportResult } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, EmptyState, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton } from "@/components/ui/primitives";

interface ReportInfo { id: string; moduleId: string; title: string; description: string; parameters: string[]; exportable: boolean }
interface Department { id: string; code: string; name: string }

const PALETTE = ["#6366f1", "#10b981", "#f43f5e", "#f59e0b", "#0ea5e9", "#8b5cf6"];

export function ReportsPage() {
  const [params, setParams] = useSearchParams();
  const list = useQuery({ queryKey: ["reports"], queryFn: () => api<ReportInfo[]>("/reports") });
  const types = useQuery({ queryKey: ["leave-types"], queryFn: () => api<LeaveTypeView[]>("/leave/types") });
  const depts = useQuery({ queryKey: ["departments"], queryFn: () => api<Department[]>("/departments") });
  const reportId = params.get("report") ?? list.data?.[0]?.id;
  const info = list.data?.find((r) => r.id === reportId);
  const [filters, setFilters] = useState<Record<string, string>>({});
  const query = useMemo(() => {
    const q = new URLSearchParams();
    Object.entries(filters).forEach(([k, v]) => { if (v && info?.parameters.includes(k)) q.set(k, v); });
    return q.toString();
  }, [filters, info]);
  const result = useQuery({
    queryKey: ["report", reportId, query],
    queryFn: () => api<ReportResult>(`/reports/${reportId}?${query}`),
    enabled: !!reportId,
    placeholderData: keepPreviousData,
  });
  const set = (k: string) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setFilters((f) => ({ ...f, [k]: e.target.value }));
  const r = result.data;

  return (
    <>
      <PageHeader title="Reports" description="Predefined, permission-checked reports computed from approved leave data."
        actions={info?.exportable && r && (
          <Button variant="secondary" onClick={() => download(`/reports/${reportId}/export.csv?${query}`, `${reportId}.csv`).catch((e) => toast.error(errorMessage(e)))}>
            <Download /> Export CSV
          </Button>
        )} />
      <div className="grid gap-5 lg:grid-cols-[260px_1fr]">
        <Card className="h-fit p-2">
          {list.isLoading ? <Skeleton className="h-40" /> : list.data?.map((rep) => (
            <button key={rep.id} onClick={() => { setParams({ report: rep.id }); setFilters({}); }}
              className={`block w-full rounded-lg px-3 py-2.5 text-left transition-colors ${rep.id === reportId ? "bg-primary-soft text-primary" : "hover:bg-surface-2"}`}>
              <p className="text-[13.5px] font-medium">{rep.title}</p>
              <p className="mt-0.5 line-clamp-2 text-[11.5px] text-muted">{rep.description}</p>
            </button>
          ))}
        </Card>
        <div className="min-w-0 space-y-4">
          {info && (
            <Card className="grid gap-3 p-4 sm:grid-cols-3 lg:grid-cols-5">
              {info.parameters.includes("from") && <Field label="From" htmlFor="from"><Input id="from" type="date" value={filters.from ?? ""} onChange={set("from")} /></Field>}
              {info.parameters.includes("to") && <Field label="To" htmlFor="to"><Input id="to" type="date" value={filters.to ?? ""} onChange={set("to")} /></Field>}
              {info.parameters.includes("year") && <Field label="Year" htmlFor="year"><Input id="year" type="number" placeholder={String(new Date().getFullYear())} value={filters.year ?? ""} onChange={set("year")} /></Field>}
              {info.parameters.includes("departmentId") && (
                <Field label="Department" htmlFor="dept"><NativeSelect id="dept" value={filters.departmentId ?? ""} onChange={set("departmentId")}>
                  <option value="">All</option>{depts.data?.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</NativeSelect></Field>
              )}
              {info.parameters.includes("leaveTypeId") && (
                <Field label="Leave type" htmlFor="lt"><NativeSelect id="lt" value={filters.leaveTypeId ?? ""} onChange={set("leaveTypeId")}>
                  <option value="">All</option>{types.data?.map((t) => <option key={t.id} value={t.id}>{t.code}</option>)}</NativeSelect></Field>
              )}
              {info.parameters.includes("scope") && (
                <Field label="Scope" htmlFor="scope"><NativeSelect id="scope" value={filters.scope ?? ""} onChange={set("scope")}>
                  <option value="">Widest allowed</option><option value="TEAM">My team</option><option value="ORG">Organization</option></NativeSelect></Field>
              )}
            </Card>
          )}
          {result.isLoading ? <Skeleton className="h-80 rounded-xl" /> : result.isError ? <Card><ErrorState message={errorMessage(result.error)} onRetry={() => result.refetch()} /></Card> : r ? (
            <Card className={result.isFetching ? "opacity-70 transition-opacity" : "transition-opacity"}>
              <div className="border-b border-border px-5 py-4">
                <h2 className="text-[15px] font-semibold">{r.title}</h2>
                <p className="mt-0.5 text-[12.5px] text-muted">
                  {Object.entries(r.period).map(([k, v]) => `${k}: ${String(v)}`).join(" · ")}
                  {Object.keys(r.filters).length > 0 && " · " + Object.entries(r.filters).map(([k, v]) => `${k}: ${String(v)}`).join(" · ")}
                </p>
              </div>
              {r.chart && r.rows.length > 0 && (
                <div className="h-72 px-3 pt-4">
                  <ResponsiveContainer>
                    <BarChart data={r.rows}>
                      <CartesianGrid strokeDasharray="3 3" stroke="var(--border)" vertical={false} />
                      <XAxis dataKey={r.chart.xKey} tick={{ fontSize: 11, fill: "var(--muted)" }} tickLine={false} axisLine={false} />
                      <YAxis tick={{ fontSize: 11, fill: "var(--muted)" }} tickLine={false} axisLine={false} width={34} />
                      <Tooltip cursor={{ fill: "var(--surface-2)" }} contentStyle={{ background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 8, fontSize: 12 }} />
                      <Legend wrapperStyle={{ fontSize: 12 }} />
                      {r.chart.series.map((s, i) => (
                        <Bar key={s} dataKey={s} stackId={r.chart!.type === "stackedBar" ? "a" : undefined} fill={PALETTE[i % PALETTE.length]}
                          radius={r.chart!.type === "stackedBar" ? 0 : [4, 4, 0, 0]} animationDuration={500} />
                      ))}
                    </BarChart>
                  </ResponsiveContainer>
                </div>
              )}
              {r.rows.length === 0 ? <EmptyState icon={<FileBarChart />} title="No data for these filters" /> : (
                <div className="scrollbar-thin max-h-[520px] overflow-auto">
                  <table className="w-full text-left text-[13px]">
                    <thead className="sticky top-0 bg-surface"><tr className="border-b border-border text-[12px] text-muted">
                      {r.columns.map((c) => <th key={c.key} className={`whitespace-nowrap px-4 py-2.5 font-medium ${c.type === "number" ? "text-right" : ""}`}>{c.label}</th>)}
                    </tr></thead>
                    <tbody>{r.rows.map((row, i) => (
                      <tr key={i} className="border-b border-border last:border-0 hover:bg-surface-2/60">
                        {r.columns.map((c) => <td key={c.key} className={`whitespace-nowrap px-4 py-2 ${c.type === "number" ? "text-right tabular-nums" : ""}`}>{row[c.key] == null ? "—" : String(row[c.key])}</td>)}
                      </tr>
                    ))}</tbody>
                  </table>
                </div>
              )}
              {r.notes.length > 0 && <ul className="border-t border-border px-5 py-3 text-[12px] text-muted">{r.notes.map((n) => <li key={n}>• {n}</li>)}</ul>}
            </Card>
          ) : null}
        </div>
      </div>
    </>
  );
}
