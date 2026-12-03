import { useEffect, useState } from "react";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { toast } from "sonner";
import { ChevronLeft, ChevronRight, Plus, Search, Users } from "lucide-react";
import { api, ApiError, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { Page } from "@/lib/types";
import { fmtDate, initials } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, EmptyState, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton } from "@/components/ui/primitives";
import { Dialog } from "@/components/ui/dialog";

interface Emp { id: string; employeeCode: string; fullName: string; email: string; jobTitle: string | null; departmentId: string | null; departmentName: string | null;
  managerId: string | null; managerName: string | null; joinDate: string; exitDate: string | null; active: boolean; userId: string | null; gender: string | null; location: string | null }
interface Department { id: string; code: string; name: string; active: boolean }

const schema = z.object({
  employeeCode: z.string().min(1, "Required").max(40).regex(/^[A-Za-z0-9._-]+$/, "Letters, digits, . _ - only"),
  firstName: z.string().min(1, "Required").max(100), lastName: z.string().min(1, "Required").max(100),
  email: z.string().email("Enter a valid email"), jobTitle: z.string().max(150).optional(),
  departmentId: z.string().optional(), managerId: z.string().optional(),
  joinDate: z.string().min(1, "Required"), exitDate: z.string().optional(), gender: z.string().optional(), location: z.string().max(60).optional(),
  initialPassword: z.string().optional().refine((v) => !v || (v.length >= 10 && /\d/.test(v) && /[a-zA-Z]/.test(v)), "10+ characters with letters and digits"),
});
type Form = z.infer<typeof schema>;

function EmployeeDialog({ open, onOpenChange, editId }: { open: boolean; onOpenChange: (o: boolean) => void; editId: string | null }) {
  const qc = useQueryClient();
  const depts = useQuery({ queryKey: ["departments"], queryFn: () => api<Department[]>("/departments") });
  const locations = useQuery({ queryKey: ["employee-locations"], queryFn: () => api<string[]>("/employees/locations"), enabled: open });
  const managers = useQuery({ queryKey: ["employees", "all-active"], queryFn: () => api<Page<Emp>>("/employees?status=ACTIVE&size=100") });
  const existing = useQuery({ queryKey: ["employee", editId], queryFn: () => api<{ employee: Emp; version: number }>(`/employees/${editId}`), enabled: !!editId && open });
  const { register, handleSubmit, reset, setError, formState: { errors, isDirty } } = useForm<Form>({ resolver: zodResolver(schema), defaultValues: { joinDate: "" } });
  useEffect(() => {
    if (!open) return;
    const e = existing.data?.employee;
    if (editId && e) {
      const [first, ...rest] = e.fullName.split(" ");
      reset({ employeeCode: e.employeeCode, firstName: first ?? "", lastName: rest.join(" "), email: e.email, jobTitle: e.jobTitle ?? "", departmentId: e.departmentId ?? "",
        managerId: e.managerId ?? "", joinDate: e.joinDate, exitDate: e.exitDate ?? "", initialPassword: "", gender: e.gender ?? "", location: e.location ?? "" });
    } else if (!editId) reset({ employeeCode: "", firstName: "", lastName: "", email: "", jobTitle: "", departmentId: "", managerId: "", joinDate: "", exitDate: "", initialPassword: "", gender: "", location: "" });
  }, [open, editId, existing.data, reset]);

  const save = useMutation({
    mutationFn: (v: Form) => {
      const body = { ...v, departmentId: v.departmentId || null, managerId: v.managerId || null, exitDate: v.exitDate || null, jobTitle: v.jobTitle || null,
        initialPassword: v.initialPassword || null, gender: v.gender || null, location: v.location?.trim() || null, version: existing.data?.version };
      return editId ? api(`/employees/${editId}`, { method: "PUT", body }) : api("/employees", { method: "POST", body });
    },
    onSuccess: () => { toast.success(editId ? "Employee updated" : "Employee created"); qc.invalidateQueries({ queryKey: ["employees"] }); qc.invalidateQueries({ queryKey: ["employee-locations"] }); onOpenChange(false); },
    onError: (e) => {
      if (e instanceof ApiError && e.body.fieldErrors?.length) e.body.fieldErrors.forEach((f) => setError(f.field as keyof Form, { message: f.message }));
      else if (e instanceof ApiError && e.code === "EMPLOYEE_CODE_TAKEN") setError("employeeCode", { message: e.message });
      else toast.error(errorMessage(e));
    },
  });
  const close = (o: boolean) => { if (!o && isDirty && !window.confirm("Discard unsaved changes?")) return; onOpenChange(o); };
  return (
    <Dialog open={open} onOpenChange={close} side="right" title={editId ? "Edit employee" : "New employee"} description="Changes are audited and published as employee events."
      footer={<><Button variant="secondary" onClick={() => close(false)}>Cancel</Button><Button loading={save.isPending} onClick={handleSubmit((v) => save.mutate(v))}>Save</Button></>}>
      {editId && existing.isLoading ? <Skeleton className="h-64" /> : (
        <form className="grid gap-4 sm:grid-cols-2" onSubmit={(e) => e.preventDefault()} noValidate>
          <Field label="First name" htmlFor="fn" error={errors.firstName?.message}><Input id="fn" {...register("firstName")} aria-invalid={!!errors.firstName} /></Field>
          <Field label="Last name" htmlFor="ln" error={errors.lastName?.message}><Input id="ln" {...register("lastName")} aria-invalid={!!errors.lastName} /></Field>
          <Field label="Employee code" htmlFor="code" error={errors.employeeCode?.message}><Input id="code" {...register("employeeCode")} aria-invalid={!!errors.employeeCode} /></Field>
          <Field label="Work email" htmlFor="em" error={errors.email?.message}><Input id="em" type="email" {...register("email")} aria-invalid={!!errors.email} /></Field>
          <Field label="Job title" htmlFor="jt"><Input id="jt" {...register("jobTitle")} /></Field>
          <Field label="Gender" htmlFor="gd" hint="Used only to offer Maternity or Paternity leave."><NativeSelect id="gd" {...register("gender")}>
            <option value="">Not recorded</option><option value="FEMALE">Female</option><option value="MALE">Male</option><option value="OTHER">Other</option></NativeSelect></Field>
          <Field label="Work location" htmlFor="loc" hint="Office or city. Regional holidays apply only to people here.">
            <Input id="loc" list="loc-options" {...register("location")} />
            <datalist id="loc-options">{locations.data?.map((l) => <option key={l} value={l} />)}</datalist></Field>
          <Field label="Department" htmlFor="dp"><NativeSelect id="dp" {...register("departmentId")}><option value="">—</option>{depts.data?.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</NativeSelect></Field>
          <Field label="Reports to" htmlFor="mg" hint="For information only. Leave is approved by the department's HR."><NativeSelect id="mg" {...register("managerId")}><option value="">—</option>
            {managers.data?.items.filter((m) => m.id !== editId).map((m) => <option key={m.id} value={m.id}>{m.fullName}</option>)}</NativeSelect></Field>
          <Field label="Join date" htmlFor="jd" error={errors.joinDate?.message}><Input id="jd" type="date" {...register("joinDate")} /></Field>
          <Field label="Exit date" htmlFor="xd"><Input id="xd" type="date" {...register("exitDate")} /></Field>
          {!editId && <>
            <Field label="Initial password (optional)" htmlFor="pw" error={errors.initialPassword?.message} hint="Creates an Employee login. To make them HR, use Users & HR."><Input id="pw" type="password" autoComplete="new-password" {...register("initialPassword")} /></Field>
          </>}
        </form>
      )}
    </Dialog>
  );
}

export function EmployeesPage() {
  const { can } = useAuth();
  const [q, setQ] = useState("");
  const [dept, setDept] = useState("");
  const [status, setStatus] = useState("ACTIVE");
  const [page, setPage] = useState(0);
  const [dialog, setDialog] = useState<{ open: boolean; id: string | null }>({ open: false, id: null });
  const depts = useQuery({ queryKey: ["departments"], queryFn: () => api<Department[]>("/departments") });
  const list = useQuery({
    queryKey: ["employees", q, dept, status, page],
    queryFn: () => api<Page<Emp>>(`/employees?page=${page}&size=20${q ? `&q=${encodeURIComponent(q)}` : ""}${dept ? `&departmentId=${dept}` : ""}${status ? `&status=${status}` : ""}`),
    placeholderData: keepPreviousData,
  });
  return (
    <>
      <PageHeader title="Employees" description={can("employee.org.read") ? "Everyone in the organization." : "People in your department."}
        actions={can("employee.manage") && <Button onClick={() => setDialog({ open: true, id: null })}><Plus /> New employee</Button>} />
      <Card>
        <div className="flex flex-wrap items-center gap-3 border-b border-border px-5 py-3">
          <div className="relative w-full sm:w-64"><Search className="absolute left-2.5 top-2.5 h-4 w-4 text-subtle" />
            <Input aria-label="Search employees" className="pl-8" placeholder="Search name, code, email" value={q} onChange={(e) => { setQ(e.target.value); setPage(0); }} /></div>
          {can("employee.org.read") && <NativeSelect aria-label="Department" className="w-44" value={dept} onChange={(e) => { setDept(e.target.value); setPage(0); }}><option value="">All departments</option>
            {depts.data?.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</NativeSelect>}
          <NativeSelect aria-label="Status" className="w-32" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }}>
            <option value="ACTIVE">Active</option><option value="INACTIVE">Inactive</option><option value="">All</option></NativeSelect>
          <span className="ml-auto text-[12px] text-muted">{list.data?.totalItems ?? 0} employee(s)</span>
        </div>
        {list.isLoading ? <Skeleton className="m-5 h-48" /> : list.isError ? <ErrorState message={errorMessage(list.error)} onRetry={() => list.refetch()} />
          : list.data!.items.length === 0 ? <EmptyState icon={<Users />} title="No employees found" /> : (
            <div className="overflow-x-auto"><table className="w-full min-w-[720px] text-left text-[13px]">
              <thead><tr className="border-b border-border text-[12px] text-muted"><th className="px-5 py-2.5 font-medium">Name</th><th className="font-medium">Department</th><th className="font-medium">Reports to</th><th className="font-medium">Joined</th><th className="px-5 font-medium">Status</th></tr></thead>
              <tbody>{list.data!.items.map((e) => (
                <tr key={e.id} className={`border-b border-border last:border-0 ${can("employee.manage") ? "cursor-pointer hover:bg-surface-2/60" : ""}`}
                  onClick={() => can("employee.manage") && setDialog({ open: true, id: e.id })}>
                  <td className="px-5 py-2.5"><div className="flex items-center gap-2.5">
                    <span className="grid h-7 w-7 place-items-center rounded-full bg-primary-soft text-[10.5px] font-semibold text-primary">{initials(e.fullName)}</span>
                    <div><p className="font-medium">{e.fullName}</p><p className="text-[12px] text-muted">{e.employeeCode} · {e.jobTitle ?? "—"}</p></div></div></td>
                  <td>{e.departmentName ?? "—"}</td><td>{e.managerName ?? "—"}</td><td>{fmtDate(e.joinDate)}</td>
                  <td className="px-5"><Badge tone={e.active ? "success" : "neutral"}>{e.active ? "Active" : "Inactive"}</Badge></td>
                </tr>
              ))}</tbody>
            </table></div>
          )}
        {list.data && list.data.totalPages > 1 && (
          <div className="flex items-center justify-end gap-2 border-t border-border px-5 py-2.5">
            <span className="text-[12px] text-muted">Page {page + 1} of {list.data.totalPages}</span>
            <Button variant="secondary" size="icon" className="h-8 w-8" disabled={page === 0} onClick={() => setPage(page - 1)} aria-label="Previous page"><ChevronLeft /></Button>
            <Button variant="secondary" size="icon" className="h-8 w-8" disabled={page + 1 >= list.data.totalPages} onClick={() => setPage(page + 1)} aria-label="Next page"><ChevronRight /></Button>
          </div>
        )}
      </Card>
      <EmployeeDialog open={dialog.open} editId={dialog.id} onOpenChange={(o) => setDialog({ open: o, id: o ? dialog.id : null })} />
    </>
  );
}
