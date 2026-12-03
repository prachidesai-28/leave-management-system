import { lazy, Suspense, type ComponentType, type ReactNode } from "react";
import { Navigate, Route, Routes, useLocation } from "react-router";
import { AnimatePresence, motion } from "motion/react";
import { useAuth } from "@/lib/auth";
import { page } from "@/lib/motion";
import { AppShell } from "@/components/layout/AppShell";
import { LoginPage } from "@/pages/LoginPage";
import { DashboardPage } from "@/pages/DashboardPage";
import { MyLeavePage } from "@/pages/leave/MyLeavePage";
import { RequestDetailPage } from "@/pages/leave/RequestDetailPage";
import { ApprovalsPage } from "@/pages/leave/ApprovalsPage";
import { CalendarPage } from "@/pages/leave/CalendarPage";
import { Card, EmptyState, Skeleton } from "@/components/ui/primitives";

const pages = import.meta.glob<Record<string, ComponentType>>("./pages/**/*.tsx");
function lazyPage(path: string, name: string) {
  return lazy<ComponentType>(async () => {
    const loader = pages[`./pages/${path}.tsx`];
    if (!loader) return { default: NotFound };
    const mod = await loader();
    return { default: mod[name] ?? NotFound };
  });
}

const StaffingPage = lazyPage("leave/StaffingPage", "StaffingPage");
const ReportsPage = lazyPage("leave/ReportsPage", "ReportsPage");
const PoliciesPage = lazyPage("leave/PoliciesPage", "PoliciesPage");
const CompOffPage = lazyPage("leave/CompOffPage", "CompOffPage");
const WorkPage = lazyPage("leave/WorkPage", "WorkPage");
const EncashmentPage = lazyPage("leave/EncashmentPage", "EncashmentPage");
const ImportPage = lazyPage("hr/ImportPage", "ImportPage");
const CopilotPage = lazyPage("CopilotPage", "CopilotPage");
const EmployeesPage = lazyPage("hr/EmployeesPage", "EmployeesPage");
const ExceptionsPage = lazyPage("hr/ExceptionsPage", "ExceptionsPage");
const BalancesPage = lazyPage("hr/BalancesPage", "BalancesPage");
const LeaveSetupPage = lazyPage("hr/LeaveSetupPage", "LeaveSetupPage");
const ModulesPage = lazyPage("admin/ModulesPage", "ModulesPage");
const IntegrationsPage = lazyPage("admin/IntegrationsPage", "IntegrationsPage");
const AiSettingsPage = lazyPage("admin/AiSettingsPage", "AiSettingsPage");
const AuditPage = lazyPage("admin/AuditPage", "AuditPage");
const UsersPage = lazyPage("admin/UsersPage", "UsersPage");

function NotFound() {
  return <Card><EmptyState title="Page not found" description="This page doesn't exist or its module isn't active." /></Card>;
}

function Animated({ children }: { children: ReactNode }) {
  const location = useLocation();
  return (
    <AnimatePresence mode="wait">
      <motion.div key={location.pathname} variants={page} initial="initial" animate="animate" exit="exit">
        <Suspense fallback={<Skeleton className="h-64 rounded-xl" />}>{children}</Suspense>
      </motion.div>
    </AnimatePresence>
  );
}

export function App() {
  const { status } = useAuth();
  const location = useLocation();
  if (status === "loading") {
    return <div className="grid h-full place-items-center"><div className="h-6 w-6 animate-spin rounded-full border-2 border-primary border-t-transparent" aria-label="Loading" /></div>;
  }
  if (status === "anonymous") {
    return (
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="*" element={<Navigate to="/login" replace state={{ from: location.pathname }} />} />
      </Routes>
    );
  }
  return (
    <AppShell>
      <Animated>
        <Routes location={location}>
          <Route path="/" element={<DashboardPage />} />
          <Route path="/login" element={<Navigate to="/" replace />} />
          <Route path="/leave/requests" element={<MyLeavePage />} />
          <Route path="/leave/requests/:id" element={<RequestDetailPage />} />
          <Route path="/leave/approvals" element={<ApprovalsPage />} />
          <Route path="/leave/calendar" element={<CalendarPage />} />
          <Route path="/leave/staffing" element={<StaffingPage />} />
          <Route path="/leave/reports" element={<ReportsPage />} />
          <Route path="/leave/policies" element={<PoliciesPage />} />
          <Route path="/leave/comp-off" element={<CompOffPage />} />
          <Route path="/leave/work" element={<WorkPage />} />
          <Route path="/leave/encashment" element={<EncashmentPage />} />
          <Route path="/hr/import" element={<ImportPage />} />
          <Route path="/ai" element={<CopilotPage />} />
          <Route path="/hr/employees" element={<EmployeesPage />} />
          <Route path="/hr/exceptions" element={<ExceptionsPage />} />
          <Route path="/hr/balances" element={<BalancesPage />} />
          <Route path="/hr/leave-setup" element={<LeaveSetupPage />} />
          <Route path="/admin/modules" element={<ModulesPage />} />
          <Route path="/admin/integrations" element={<IntegrationsPage />} />
          <Route path="/admin/ai" element={<AiSettingsPage />} />
          <Route path="/admin/audit" element={<AuditPage />} />
          <Route path="/admin/users" element={<UsersPage />} />
          <Route path="*" element={<NotFound />} />
        </Routes>
      </Animated>
    </AppShell>
  );
}
