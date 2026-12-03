import { useState } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { motion } from "motion/react";
import { CalendarCheck, ShieldCheck, Sparkles } from "lucide-react";
import { useAuth } from "@/lib/auth";
import { errorMessage } from "@/lib/api";
import { Button } from "@/components/ui/button";
import { Field, Input } from "@/components/ui/primitives";
import { ease } from "@/lib/motion";

const schema = z.object({ email: z.string().email("Enter a valid email"), password: z.string().min(1, "Enter your password") });
type FormValues = z.infer<typeof schema>;

const DEMO = [
  { email: "neha.kapoor@nexora.in", label: "Employee (Neha)" },
  { email: "arjun.mehta@nexora.in", label: "Manager (Arjun)" },
  { email: "priya.sharma@nexora.in", label: "HR · Engineering (Priya)" },
  { email: "admin@nexora.in", label: "Super Admin" },
];

export function LoginPage() {
  const { login } = useAuth();
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, setValue, formState: { errors, isSubmitting } } = useForm<FormValues>({ resolver: zodResolver(schema) });
  const showDemo = import.meta.env.DEV;

  const onSubmit = async (v: FormValues) => {
    setError(null);
    try { await login(v.email, v.password); } catch (e) { setError(errorMessage(e)); }
  };

  return (
    <div className="grid min-h-full lg:grid-cols-2">
      <div className="relative hidden overflow-hidden bg-[#0d0f1a] lg:block">
        <div className="absolute inset-0 bg-[radial-gradient(ellipse_at_20%_20%,rgba(99,102,241,0.35),transparent_55%),radial-gradient(ellipse_at_80%_80%,rgba(139,92,246,0.25),transparent_50%)]" />
        <div className="relative flex h-full flex-col justify-between p-12 text-white">
          <div className="flex items-center gap-2.5">
            <div className="grid h-8 w-8 place-items-center rounded-lg bg-white/10 text-sm font-bold ring-1 ring-white/20">L</div>
            <span className="font-semibold">Leave Management System</span>
          </div>
          <motion.div initial={{ opacity: 0, y: 12 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.5, ease: ease.out }} className="max-w-md space-y-6">
            <h1 className="text-4xl font-semibold leading-tight tracking-tight">Leave management that employees, HR and admins actually trust.</h1>
            <ul className="space-y-3 text-[15px] text-white/75">
              <li className="flex gap-3"><CalendarCheck className="mt-0.5 h-5 w-5 text-indigo-300" /> Ledger-backed balances, policy versions and clean approvals.</li>
              <li className="flex gap-3"><Sparkles className="mt-0.5 h-5 w-5 text-indigo-300" /> An AI copilot grounded in real, authorized data.</li>
              <li className="flex gap-3"><ShieldCheck className="mt-0.5 h-5 w-5 text-indigo-300" /> Every consequential action confirmed by a human and audited.</li>
            </ul>
          </motion.div>
          <p className="text-[12px] text-white/40">Leave Management System · v1.0</p>
        </div>
      </div>
      <div className="flex items-center justify-center p-6">
        <motion.div initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.35, ease: ease.out }} className="w-full max-w-sm">
          <h2 className="text-2xl font-semibold tracking-tight">Sign in</h2>
          <p className="mt-1 text-sm text-muted">Use your work account.</p>
          <form onSubmit={handleSubmit(onSubmit)} className="mt-8 space-y-4" noValidate>
            <Field label="Email" htmlFor="email" error={errors.email?.message}>
              <Input id="email" type="email" autoComplete="username" aria-invalid={!!errors.email} aria-describedby={errors.email ? "email-error" : undefined} {...register("email")} />
            </Field>
            <Field label="Password" htmlFor="password" error={errors.password?.message}>
              <Input id="password" type="password" autoComplete="current-password" aria-invalid={!!errors.password} {...register("password")} />
            </Field>
            {error && <p role="alert" className="rounded-lg bg-danger-soft px-3 py-2 text-[13px] text-danger">{error}</p>}
            <Button type="submit" className="w-full" size="lg" loading={isSubmitting}>Sign in</Button>
          </form>
          {showDemo && (
            <div className="mt-8 rounded-xl border border-dashed border-border p-4">
              <p className="text-[12px] font-medium text-muted">Local demo accounts (development build only)</p>
              <div className="mt-2 grid gap-2">
                {DEMO.map((d) => (
                  <button key={d.email} type="button" onClick={() => { setValue("email", d.email); setValue("password", "Demo@12345"); }}
                    className="flex min-w-0 items-center justify-between gap-3 rounded-lg border border-border px-3 py-2 text-left text-[12.5px] hover:bg-surface-2">
                    <span className="shrink-0 font-medium">{d.label}</span>
                    <span className="truncate text-subtle">{d.email}</span>
                  </button>
                ))}
              </div>
            </div>
          )}
        </motion.div>
      </div>
    </div>
  );
}
