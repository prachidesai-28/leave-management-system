import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { motion } from "motion/react";
import { BookOpen } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { LeaveTypeView } from "@/lib/types";
import { fadeUp } from "@/lib/motion";
import { fmtDate } from "@/lib/utils";
import { Badge, Card, CardHeader, EmptyState, ErrorState, PageHeader, Skeleton } from "@/components/ui/primitives";

export interface PolicyDoc { id: string; title: string; versionLabel: string; effectiveFrom: string; status: string; publishedAt: string | null; sections: { ordinal: number; anchor: string; heading: string; body: string }[] }
export interface PolicyVersion { id: string; leaveTypeId: string; versionNo: number; effectiveFrom: string; effectiveTo: string | null; rules: Record<string, unknown>; createdAt: string }

function RulesTable({ type }: { type: LeaveTypeView }) {
  const q = useQuery({ queryKey: ["policies", type.id], queryFn: () => api<PolicyVersion[]>(`/leave/config/types/${type.id}/policies`) });
  const current = q.data?.find((p) => p.effectiveFrom <= new Date().toISOString().slice(0, 10) && (!p.effectiveTo || p.effectiveTo >= new Date().toISOString().slice(0, 10)));
  if (q.isLoading) return <Skeleton className="h-32" />;
  if (!current) return <p className="px-5 py-4 text-[13px] text-muted">No policy is currently in effect.</p>;
  const r = current.rules as Record<string, string | number | boolean | null>;
  const rows: [string, string][] = [
    ["Annual allocation", `${r.annualAllocation} days`],
    ["Accrual", r.accrualMethod === "MONTHLY" ? "Monthly" : "Upfront on 1 January"],
    ["Carry-forward", Number(r.carryForwardMax) > 0 ? `Up to ${r.carryForwardMax} days${r.carryForwardExpiryMonths ? `, expires after ${r.carryForwardExpiryMonths} month(s)` : ""}` : "None"],
    ["Notice", Number(r.minNoticeDays) > 0 ? `${r.minNoticeDays} day(s)` : "None"],
    ["Max per request", r.maxConsecutiveDays ? `${r.maxConsecutiveDays} days` : "No limit"],
    ["Document", r.documentRequiredAfterDays != null ? `Required beyond ${r.documentRequiredAfterDays} day(s)` : "Not required"],
    ["Past dates", r.allowBackdated ? "Allowed (60 days)" : "Not allowed"],
    ["Cancel after approval", r.allowCancelAfterApproval ? "Before the leave starts" : "Contact HR"],
  ];
  return (
    <dl className="grid gap-x-6 gap-y-2 border-t border-border px-5 py-4 text-[13px] sm:grid-cols-2">
      {rows.map(([k, v]) => <div key={k} className="flex justify-between gap-3 border-b border-dashed border-border pb-1.5"><dt className="text-muted">{k}</dt><dd className="text-right font-medium">{v}</dd></div>)}
      <p className="text-[11.5px] text-subtle sm:col-span-2">Policy v{current.versionNo}, effective {fmtDate(current.effectiveFrom)}</p>
    </dl>
  );
}

export function PoliciesPage() {
  const types = useQuery({ queryKey: ["leave-types"], queryFn: () => api<LeaveTypeView[]>("/leave/types") });
  const docs = useQuery({ queryKey: ["policy-docs"], queryFn: () => api<PolicyDoc[]>("/leave/policy-documents") });
  const published = docs.data?.filter((d) => d.status === "PUBLISHED") ?? [];
  const [active, setActive] = useState<string | null>(null);
  return (
    <>
      <PageHeader title="Leave policies" description="The rules the system enforces, and the published policy text." />
      <div className="grid gap-5 lg:grid-cols-3">
        {types.data?.filter((t) => t.active).map((t) => (
          <Card key={t.id}>
            <CardHeader title={<span className="flex items-center gap-2"><span className="h-2.5 w-2.5 rounded-full" style={{ background: t.color }} />{t.name} ({t.code})</span>}
              description={t.description ?? undefined} action={(t.medical || !t.paid || t.eligibleGender !== "ANY") ? <span className="flex gap-1">
                {t.medical && <Badge>Medical</Badge>}{!t.paid && <Badge>Unpaid</Badge>}
                {t.eligibleGender === "FEMALE" && <Badge>Women</Badge>}{t.eligibleGender === "MALE" && <Badge>Men</Badge>}</span> : !t.generalPurpose ? <Badge>Special</Badge> : undefined} />
            <RulesTable type={t} />
          </Card>
        ))}
      </div>
      <h2 className="mb-3 mt-8 text-[17px] font-semibold tracking-tight">Policy documents</h2>
      {docs.isLoading ? <Skeleton className="h-48 rounded-xl" /> : docs.isError ? <Card><ErrorState message={errorMessage(docs.error)} /></Card>
        : published.length === 0 ? <Card><EmptyState icon={<BookOpen />} title="No published policy documents" /></Card> : published.map((d) => (
          <Card key={d.id} className="mb-4">
            <CardHeader title={d.title} description={`Version ${d.versionLabel} · effective ${fmtDate(d.effectiveFrom)}`} />
            <div className="grid gap-0 border-t border-border lg:grid-cols-[220px_1fr]">
              <nav aria-label="Sections" className="border-b border-border p-3 lg:border-b-0 lg:border-r">
                {d.sections.map((s) => (
                  <a key={s.anchor} href={`#${s.anchor}`} onClick={() => setActive(s.anchor)}
                    className={`block rounded-md px-2.5 py-1.5 text-[13px] ${active === s.anchor ? "bg-surface-2 font-medium" : "text-muted hover:text-fg"}`}>{s.heading}</a>
                ))}
              </nav>
              <div className="space-y-6 px-6 py-5">
                {d.sections.map((s) => (
                  <motion.section key={s.anchor} id={s.anchor} variants={fadeUp} initial="hidden" whileInView="show" viewport={{ once: true }} className="scroll-mt-20">
                    <h3 className="text-[15px] font-semibold">{s.heading}</h3>
                    <p className="mt-1.5 whitespace-pre-wrap text-[13.5px] leading-relaxed text-fg/90">{s.body}</p>
                  </motion.section>
                ))}
              </div>
            </div>
          </Card>
        ))}
    </>
  );
}
