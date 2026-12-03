import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { motion } from "motion/react";
import { toast } from "sonner";
import { CheckCircle2, Download, FileUp, TriangleAlert } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { BalanceImportResult, EmployeeImportResult, ImportRowError } from "@/lib/types";
import { fadeUp, stagger } from "@/lib/motion";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, Field, PageHeader, Textarea } from "@/components/ui/primitives";

const EMPLOYEE_TEMPLATE = `employee_code,first_name,last_name,email,join_date,job_title,department_code,manager_code,gender,location,initial_password
E100,Asha,Rao,asha.rao@example.com,2026-01-15,Engineer,ENG,E001,FEMALE,Bengaluru,
E101,Vikram,Shah,vikram.shah@example.com,2026-02-01,Analyst,ENG,E100,MALE,Mumbai,
`;
const BALANCE_TEMPLATE = `employee_code,leave_type_code,days,year,reason
E100,EL,6.5,,Carried over from old system
E100,CL,2,,Opening balance
`;

/** Bulk data import from CSV: employees, and opening leave balances when moving from another system. */
export function ImportPage() {
  const { can } = useAuth();
  return (
    <motion.div variants={stagger} initial="hidden" animate="show" className="space-y-5">
      <PageHeader title="Import data" description="Upload CSV files exported from a spreadsheet or your old HR system. Check a file first: nothing is saved until every row is valid." />
      {can("employee.manage") && (
        <ImportCard<EmployeeImportResult> title="Employees" endpoint="/employees/import" template={EMPLOYEE_TEMPLATE} templateName="employees-template.csv"
          invalidate={["employees", "employee-locations"]}
          description={<>Required columns: <code>employee_code, first_name, last_name, email, join_date</code> (YYYY-MM-DD). Optional: job_title, department_code, manager_code (an existing employee or one earlier in the file), gender (FEMALE / MALE / OTHER), location, initial_password (creates a login).</>}
          summary={(r) => r.saved ? `${r.created} employee(s) created.` : `${r.rows} row(s) look good. Nothing saved yet.`} />
      )}
      {can("leave.balance.adjust") && (
        <ImportCard<BalanceImportResult> title="Opening leave balances" endpoint="/leave/balances/import" template={BALANCE_TEMPLATE} templateName="balances-template.csv"
          invalidate={["balances", "dashboard"]}
          description={<>Columns: <code>employee_code, leave_type_code, days</code>, optional <code>year</code> (leave year it starts in; default current) and <code>reason</code>. Positive days are added, negative days taken away. Uploading the same file again changes nothing.</>}
          summary={(r) => r.saved ? `${r.posted} balance(s) updated${r.alreadyImported ? `, ${r.alreadyImported} already imported earlier` : ""}.`
            : `${r.rows} row(s) look good${r.alreadyImported ? ` (${r.alreadyImported} already imported)` : ""}. Nothing saved yet.`} />
      )}
    </motion.div>
  );
}

type Result = { dryRun: boolean; saved: boolean; rows: number; errors: ImportRowError[] };

function ImportCard<R extends Result>({ title, description, endpoint, template, templateName, summary, invalidate }: {
  title: string; description: React.ReactNode; endpoint: string; template: string; templateName: string; summary: (r: R) => string; invalidate: string[];
}) {
  const qc = useQueryClient();
  const [csv, setCsv] = useState("");
  const [fileName, setFileName] = useState<string | null>(null);
  const [result, setResult] = useState<R | null>(null);
  const run = useMutation({
    mutationFn: (dryRun: boolean) => api<R>(endpoint, { method: "POST", body: { csv, dryRun } }),
    onSuccess: (r) => {
      setResult(r);
      if (r.saved) {
        toast.success(summary(r));
        invalidate.forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
      } else if (r.errors.length) toast.error(`${r.errors.length} problem(s) found. Nothing was saved.`);
    },
    onError: (e) => { setResult(null); toast.error(errorMessage(e)); },
  });
  const onFile = async (f: File | undefined) => {
    if (!f) return;
    if (f.size > 2_000_000) { toast.error("The file is larger than 2 MB"); return; }
    setCsv(await f.text());
    setFileName(f.name);
    setResult(null);
  };
  const downloadTemplate = () => {
    const url = URL.createObjectURL(new Blob([template], { type: "text/csv" }));
    const a = document.createElement("a");
    a.href = url;
    a.download = templateName;
    a.click();
    URL.revokeObjectURL(url);
  };
  const id = title.toLowerCase().replace(/\W+/g, "-");
  return (
    <motion.div variants={fadeUp}>
      <Card>
        <CardHeader title={title} description={description}
          action={<Button size="sm" variant="ghost" onClick={downloadTemplate}><Download /> Template</Button>} />
        <div className="space-y-3 border-t border-border px-5 py-4">
          <div className="flex flex-wrap items-center gap-3">
            <label className="inline-flex cursor-pointer items-center gap-2 rounded-lg border border-border px-3 py-1.5 text-[13px] font-medium hover:bg-surface-2">
              <FileUp className="size-4" aria-hidden /> Choose CSV file
              <input type="file" accept=".csv,text/csv" className="sr-only" onChange={(e) => { onFile(e.target.files?.[0]); e.target.value = ""; }} />
            </label>
            <span className="text-[12px] text-muted">{fileName ?? "or paste the rows below"}</span>
          </div>
          <Field label="CSV" htmlFor={`${id}-csv`}>
            <Textarea id={`${id}-csv`} rows={6} className="font-mono text-[12px]" placeholder={template.split("\n")[0]} value={csv}
              onChange={(e) => { setCsv(e.target.value); setFileName(null); setResult(null); }} />
          </Field>
          <div className="flex flex-wrap gap-2">
            <Button variant="secondary" disabled={!csv.trim()} loading={run.isPending && run.variables === true} onClick={() => run.mutate(true)}>Check file</Button>
            <Button disabled={!csv.trim() || (result != null && result.errors.length > 0)} loading={run.isPending && run.variables === false} onClick={() => run.mutate(false)}>Import</Button>
          </div>
          {result && (result.errors.length === 0 ? (
            <p className="flex items-center gap-2 rounded-lg bg-success-soft px-3 py-2 text-[13px] text-success"><CheckCircle2 className="size-4" aria-hidden /> {summary(result)}</p>
          ) : (
            <div className="rounded-lg border border-danger/30">
              <p className="flex items-center gap-2 bg-danger-soft px-3 py-2 text-[13px] text-danger"><TriangleAlert className="size-4" aria-hidden />
                {result.errors.length} problem(s) found. Nothing was saved. Fix them and check again.</p>
              <table className="w-full text-left text-[12.5px]">
                <thead className="text-muted"><tr><th className="px-3 py-1.5 font-medium">Line</th><th className="px-3 py-1.5 font-medium">Column</th><th className="px-3 py-1.5 font-medium">Problem</th></tr></thead>
                <tbody>
                  {result.errors.slice(0, 200).map((e, i) => (
                    <tr key={i} className="border-t border-border"><td className="px-3 py-1.5 tabular-nums">{e.line}</td><td className="px-3 py-1.5">{e.column ?? "-"}</td><td className="px-3 py-1.5">{e.message}</td></tr>
                  ))}
                </tbody>
              </table>
            </div>
          ))}
        </div>
      </Card>
    </motion.div>
  );
}
