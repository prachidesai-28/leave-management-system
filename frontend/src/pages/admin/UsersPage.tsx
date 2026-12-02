import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { UserPlus, UserRoundCog } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { Page } from "@/lib/types";
import { roleLabel } from "@/lib/roles";
import { fmtDate } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Badge, Card, CardHeader, EmptyState, ErrorState, Field, Input, NativeSelect, PageHeader, Skeleton } from "@/components/ui/primitives";
import { ConfirmDialog, Dialog } from "@/components/ui/dialog";

interface UserView { id: string; email: string; displayName: string; status: string; roles: string[]; lastLoginAt: string | null }
interface Appointment { userId: string; employeeId: string | null; employeeCode: string | null; fullName: string; loginEmail: string; departmentId: string;
  departmentName: string; accountStatus: string; lastLoginAt: string | null; assignedAt: string }
interface Department { id: string; name: string; active: boolean }
interface EmployeeRef { id: string; employeeCode: string; fullName: string; email: string; departmentId: string | null; departmentName: string | null; userId: string | null }

/** Roles the Super Admin can toggle directly; Department HR is given through "Appoint HR" so it always has a department. */
const DIRECT_ROLES = ["EMPLOYEE", "PLATFORM_ADMIN"];

function AppointDialog({ open, onOpenChange, preset }: { open: boolean; onOpenChange: (o: boolean) => void; preset: Appointment | null }) {
  const qc = useQueryClient();
  const [q, setQ] = useState("");
  const [emp, setEmp] = useState<EmployeeRef | null>(null);
  const [dept, setDept] = useState("");
  const [login, setLogin] = useState("");
  const [password, setPassword] = useState("");
  const depts = useQuery({ queryKey: ["departments"], queryFn: () => api<Department[]>("/departments") });
  const search = useQuery({ queryKey: ["employees", "appoint", q], queryFn: () => api<Page<EmployeeRef>>(`/employees?q=${encodeURIComponent(q)}&size=6&status=ACTIVE`), enabled: q.length >= 2 && !preset });
  const reset = () => { setQ(""); setEmp(null); setDept(""); setLogin(""); setPassword(""); };
  const employeeId = preset?.employeeId ?? emp?.id;
  const needsLogin = !preset && !!emp && !emp.userId;
  const save = useMutation({
    mutationFn: () => api<Appointment>("/hr-appointments", { method: "POST", body: { employeeId, departmentId: dept || preset?.departmentId,
      loginEmail: needsLogin ? (login || emp!.email) : null, password: password || null } }),
    onSuccess: (a) => { toast.success(`${a.fullName} is now HR for ${a.departmentName}. Sign in with ${a.loginEmail}.`); qc.invalidateQueries({ queryKey: ["hr-appointments"] });
      qc.invalidateQueries({ queryKey: ["platform-users"] }); reset(); onOpenChange(false); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const passwordOk = !password || (password.length >= 10 && /\d/.test(password) && /[a-zA-Z]/.test(password));
  const valid = !!employeeId && !!(dept || preset) && passwordOk && (!needsLogin || password.length > 0);

  return (
    <Dialog open={open} onOpenChange={(o) => { if (!o) reset(); onOpenChange(o); }} title={preset ? `Change ${preset.fullName}` : "Appoint department HR"}
      description="HR can view their department, run its reports and approve its employees' leave. Their own leave is approved by a Super Admin."
      footer={<><Button variant="secondary" onClick={() => onOpenChange(false)}>Cancel</Button><Button disabled={!valid} loading={save.isPending} onClick={() => save.mutate()}>Save</Button></>}>
      <div className="space-y-4">
        {!preset && (
          <Field label="Employee" htmlFor="ap-q" hint={emp ? undefined : "Type at least 2 letters of a name, code or email."}>
            {emp ? (
              <div className="flex items-center justify-between rounded-lg border border-border px-3 py-2 text-[13px]">
                <span><b>{emp.fullName}</b> <span className="text-muted">· {emp.employeeCode} · {emp.departmentName ?? "no department"}</span></span>
                <Button size="sm" variant="ghost" onClick={() => setEmp(null)}>Change</Button>
              </div>
            ) : (
              <>
                <Input id="ap-q" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search employees" autoComplete="off" />
                <ul className="mt-1">{search.data?.items.map((e) => (
                  <li key={e.id}><button type="button" className="w-full rounded-lg px-3 py-2 text-left text-[13px] hover:bg-surface-2"
                    onClick={() => { setEmp(e); if (!dept && e.departmentId) setDept(e.departmentId); }}>
                    <span className="font-medium">{e.fullName}</span> <span className="text-muted">· {e.employeeCode} · {e.departmentName ?? "—"}</span></button></li>
                ))}</ul>
              </>
            )}
          </Field>
        )}
        <Field label="Department they look after" htmlFor="ap-d">
          <NativeSelect id="ap-d" value={dept || preset?.departmentId || ""} onChange={(e) => setDept(e.target.value)}>
            <option value="">Select…</option>{depts.data?.filter((d) => d.active).map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
          </NativeSelect>
        </Field>
        {needsLogin && (
          <Field label="Login ID (email)" htmlFor="ap-l" hint="This person has no login yet. They will sign in with this email.">
            <Input id="ap-l" type="email" value={login} placeholder={emp?.email} onChange={(e) => setLogin(e.target.value)} />
          </Field>
        )}
        {(needsLogin || emp || preset) && (
          <Field label={needsLogin ? "Password" : "New password (optional)"} htmlFor="ap-p" error={passwordOk ? undefined : "10+ characters with letters and digits"}
            hint={needsLogin ? "Share it with them privately; they can change it after signing in." : "Leave blank to keep their current password."}>
            <Input id="ap-p" type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} />
          </Field>
        )}
      </div>
    </Dialog>
  );
}

export function UsersPage() {
  const qc = useQueryClient();
  const users = useQuery({ queryKey: ["platform-users"], queryFn: () => api<UserView[]>("/platform/users") });
  const hr = useQuery({ queryKey: ["hr-appointments"], queryFn: () => api<Appointment[]>("/hr-appointments") });
  const [appoint, setAppoint] = useState<{ open: boolean; preset: Appointment | null }>({ open: false, preset: null });
  const [removing, setRemoving] = useState<Appointment | null>(null);
  const [edit, setEdit] = useState<UserView | null>(null);
  const [sel, setSel] = useState<string[]>([]);
  const refresh = () => { qc.invalidateQueries({ queryKey: ["platform-users"] }); qc.invalidateQueries({ queryKey: ["hr-appointments"] }); };
  const remove = useMutation({ mutationFn: (a: Appointment) => api(`/hr-appointments/${a.userId}`, { method: "DELETE" }),
    onSuccess: () => { toast.success("HR access removed"); setRemoving(null); refresh(); }, onError: (e) => toast.error(errorMessage(e)) });
  const save = useMutation({ mutationFn: () => api(`/platform/users/${edit!.id}/roles`, { method: "PUT", body: { roles: sel } }),
    onSuccess: () => { toast.success("Roles updated; the user's sessions were signed out"); setEdit(null); refresh(); }, onError: (e) => toast.error(errorMessage(e)) });
  const status = useMutation({ mutationFn: (u: UserView) => api(`/platform/users/${u.id}/status`, { method: "PUT", body: { status: u.status === "ACTIVE" ? "DISABLED" : "ACTIVE" } }),
    onSuccess: refresh, onError: (e) => toast.error(errorMessage(e)) });

  return (
    <>
      <PageHeader title="Users & HR" description="Appoint HR for each department and manage who can sign in."
        actions={<Button onClick={() => setAppoint({ open: true, preset: null })}><UserPlus /> Appoint HR</Button>} />

      <Card className="mb-5">
        <CardHeader title="Department HR" description="Each HR approves leave for their department. HR leave comes to you." />
        {hr.isLoading ? <Skeleton className="m-5 h-24" /> : hr.isError ? <ErrorState message={errorMessage(hr.error)} /> : hr.data!.length === 0 ? (
          <EmptyState icon={<UserRoundCog />} title="No HR appointed yet" description="Until you appoint one, employees' leave comes to you." />
        ) : (
          <ul className="divide-y divide-border border-t border-border">{hr.data!.map((a) => (
            <li key={a.userId} className="flex flex-wrap items-center gap-3 px-5 py-3 text-[13px]">
              <div className="min-w-0 flex-1">
                <p className="font-medium">{a.fullName} {a.accountStatus !== "ACTIVE" && <Badge tone="danger">disabled</Badge>}</p>
                <p className="text-[12px] text-muted">{a.loginEmail} · last sign-in {a.lastLoginAt ? fmtDate(a.lastLoginAt, "d MMM, HH:mm") : "never"}</p>
              </div>
              <Badge tone="primary">{a.departmentName}</Badge>
              <Button size="sm" variant="secondary" onClick={() => setAppoint({ open: true, preset: a })}>Change</Button>
              <Button size="sm" variant="ghost" onClick={() => setRemoving(a)}>Remove</Button>
            </li>
          ))}</ul>
        )}
      </Card>

      <Card>
        <CardHeader title="All sign-ins" />
        {users.isLoading ? <Skeleton className="m-5 h-64" /> : users.isError ? <ErrorState message={errorMessage(users.error)} /> : (
          <div className="overflow-x-auto border-t border-border"><table className="w-full min-w-[560px] text-left text-[13px]">
            <thead><tr className="border-b border-border text-[12px] text-muted"><th className="px-5 py-2.5 font-medium">User</th><th className="font-medium">Role</th><th className="font-medium">Last sign-in</th><th className="px-5 font-medium" /></tr></thead>
            <tbody>{users.data!.map((u) => (
              <tr key={u.id} className="border-b border-border last:border-0">
                <td className="px-5 py-2.5"><p className="font-medium">{u.displayName} {u.status !== "ACTIVE" && <Badge tone="danger">disabled</Badge>}</p><p className="text-[12px] text-muted">{u.email}</p></td>
                <td className="py-2.5"><div className="flex flex-wrap gap-1">{u.roles.filter((r) => r !== "EMPLOYEE" || u.roles.length === 1).map((r) =>
                  <Badge key={r} tone={r === "EMPLOYEE" ? "neutral" : "primary"}>{roleLabel(r)}</Badge>)}</div></td>
                <td className="py-2.5 text-muted">{u.lastLoginAt ? fmtDate(u.lastLoginAt, "d MMM, HH:mm") : "never"}</td>
                <td className="px-5 py-2.5 text-right"><div className="flex justify-end gap-1">
                  <Button size="sm" variant="secondary" onClick={() => { setEdit(u); setSel(u.roles); }}>Role</Button>
                  <Button size="sm" variant="ghost" onClick={() => status.mutate(u)}>{u.status === "ACTIVE" ? "Disable" : "Enable"}</Button></div></td>
              </tr>
            ))}</tbody>
          </table></div>
        )}
      </Card>

      <AppointDialog open={appoint.open} preset={appoint.preset} onOpenChange={(o) => setAppoint({ open: o, preset: o ? appoint.preset : null })} />
      <ConfirmDialog open={!!removing} onOpenChange={(o) => !o && setRemoving(null)} title="Remove HR access?" confirmLabel="Remove" loading={remove.isPending}
        onConfirm={() => removing && remove.mutate(removing)}
        description={`${removing?.fullName} stays an employee but can no longer see or approve ${removing?.departmentName} leave.`} />
      <Dialog open={!!edit} onOpenChange={(o) => !o && setEdit(null)} title={`Role for ${edit?.displayName}`}
        description="To make someone HR, use Appoint HR so they get a department."
        footer={<Button loading={save.isPending} onClick={() => save.mutate()}>Save</Button>}>
        <div className="space-y-2">{DIRECT_ROLES.map((code) => (
          <label key={code} className="flex items-start gap-3 rounded-lg border border-border p-3 text-[13px]">
            <input type="checkbox" className="mt-0.5" checked={sel.includes(code)} onChange={(e) => setSel(e.target.checked ? [...sel, code] : sel.filter((x) => x !== code))} />
            <span><span className="font-medium">{roleLabel(code)}</span><span className="mt-0.5 block text-[11.5px] text-muted">
              {code === "PLATFORM_ADMIN" ? "Everything: all departments, HR appointments, HR leave approvals, policies and AI settings." : "Apply for leave and see their own balances."}</span></span>
          </label>
        ))}</div>
      </Dialog>
    </>
  );
}
