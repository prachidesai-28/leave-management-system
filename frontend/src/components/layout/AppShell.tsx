import { useEffect, useMemo, useState, type ReactNode } from "react";
import { NavLink, useLocation, useNavigate } from "react-router";
import { useQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, motion } from "motion/react";
import * as Popover from "@radix-ui/react-popover";
import * as DropdownMenu from "@radix-ui/react-dropdown-menu";
import { Bell, CalendarDays, CalendarPlus, Home, ListChecks, LogOut, Menu, Moon, Search, Sparkles, Sun, X } from "lucide-react";
import { api } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { useApproverStatus } from "@/components/leave/Approvals";
import type { NavItem, NotificationView, Page } from "@/lib/types";
import { cn, initials } from "@/lib/utils";
import { ease } from "@/lib/motion";
import { primaryRole } from "@/lib/roles";
import { NavIcon } from "../Icon";
import { Button } from "../ui/button";
import { formatDistanceToNow, parseISO } from "date-fns";
import { AssistantPanel } from "../ai/AssistantPanel";
import { CommandPalette } from "./CommandPalette";

const SECTION_ORDER = ["Workspace", "Manage", "Organization", "Administration"];

function useTheme() {
  const [dark, setDark] = useState(() => document.documentElement.classList.contains("dark"));
  useEffect(() => {
    document.documentElement.classList.toggle("dark", dark);
    try { localStorage.setItem("hrp-theme", dark ? "dark" : "light"); } catch { /* storage unavailable */ }
  }, [dark]);
  return [dark, setDark] as const;
}

function Sidebar({ items, onNavigate }: { items: NavItem[]; onNavigate?: () => void }) {
  const sections = SECTION_ORDER.map((s) => ({ s, items: items.filter((i) => i.section === s) })).filter((g) => g.items.length);
  return (
    <nav aria-label="Main" className="flex h-full flex-col">
      <div className="flex h-14 items-center gap-2.5 px-4">
        <div className="grid h-7 w-7 place-items-center rounded-lg bg-gradient-to-br from-indigo-500 to-violet-500 text-[13px] font-bold text-white shadow-sm">L</div>
        <div className="leading-tight">
          <div className="text-[14px] font-semibold tracking-tight">Leave Management</div>
          <div className="text-[11px] text-subtle">System</div>
        </div>
      </div>
      <div className="scrollbar-thin flex-1 space-y-5 overflow-y-auto px-2.5 pb-4 pt-2">
        {sections.map((g) => (
          <div key={g.s}>
            <div className="px-2 pb-1.5 text-[11px] font-medium uppercase tracking-wider text-subtle">{g.s}</div>
            <ul className="space-y-0.5">
              {g.items.map((i) => (
                <li key={i.id}>
                  <NavLink to={i.path} end={i.path === "/"} onClick={onNavigate}
                    className={({ isActive }) => cn("group relative flex items-center gap-2.5 rounded-lg px-2.5 py-1.5 text-[13.5px] transition-colors",
                      isActive ? "text-fg font-medium" : "text-muted hover:bg-surface-2 hover:text-fg")}>
                    {({ isActive }) => (
                      <>
                        {isActive && <motion.span layoutId="nav-active" className="absolute inset-0 rounded-lg bg-surface-2 ring-1 ring-border" transition={{ duration: 0.2, ease: ease.out }} />}
                        <NavIcon name={i.icon} className="relative h-4 w-4" />
                        <span className="relative">{i.label}</span>
                      </>
                    )}
                  </NavLink>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </div>
    </nav>
  );
}

function Notifications() {
  const qc = useQueryClient();
  const navigate = useNavigate();
  const count = useQuery({ queryKey: ["notifications", "count"], queryFn: () => api<{ count: number }>("/notifications/unread-count"), refetchInterval: 30_000 });
  const list = useQuery({ queryKey: ["notifications", "list"], queryFn: () => api<Page<NotificationView>>("/notifications?size=15") });
  const read = useMutation({
    mutationFn: (id: string) => api(`/notifications/${id}/read`, { method: "POST" }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["notifications"] }),
  });
  const readAll = useMutation({ mutationFn: () => api("/notifications/read-all", { method: "POST" }), onSuccess: () => qc.invalidateQueries({ queryKey: ["notifications"] }) });
  const unread = count.data?.count ?? 0;
  return (
    <Popover.Root onOpenChange={(o) => o && list.refetch()}>
      <Popover.Trigger asChild>
        <Button variant="ghost" size="icon" aria-label={`Notifications${unread ? `, ${unread} unread` : ""}`} className="relative">
          <Bell />
          <AnimatePresence>
            {unread > 0 && (
              <motion.span initial={{ scale: 0 }} animate={{ scale: 1 }} exit={{ scale: 0 }}
                className="absolute right-1 top-1 grid h-4 min-w-4 place-items-center rounded-full bg-danger px-1 text-[10px] font-semibold text-white">
                {unread > 9 ? "9+" : unread}
              </motion.span>
            )}
          </AnimatePresence>
        </Button>
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="end" sideOffset={8} className="z-50 w-[min(380px,calc(100vw-1rem))] rounded-xl border border-border bg-surface shadow-pop data-[state=open]:animate-in">
          <div className="flex items-center justify-between border-b border-border px-4 py-3">
            <span className="text-sm font-semibold">Notifications</span>
            {unread > 0 && <button className="text-[12px] font-medium text-primary hover:underline" onClick={() => readAll.mutate()}>Mark all read</button>}
          </div>
          <div className="scrollbar-thin max-h-[420px] overflow-y-auto" aria-live="polite">
            {list.data?.items.length ? list.data.items.map((n) => (
              <button key={n.id} onClick={() => { if (!n.readAt) read.mutate(n.id); if (n.link) navigate(n.link); }}
                className={cn("block w-full border-b border-border px-4 py-3 text-left transition-colors last:border-0 hover:bg-surface-2", !n.readAt && "bg-primary-soft/40")}>
                <div className="flex items-start gap-2">
                  {!n.readAt && <span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-primary" aria-label="Unread" />}
                  <div className="min-w-0">
                    <p className="text-[13px] font-medium">{n.title}</p>
                    <p className="mt-0.5 line-clamp-2 text-[12.5px] text-muted">{n.body}</p>
                    <p className="mt-1 text-[11px] text-subtle">{formatDistanceToNow(parseISO(n.createdAt), { addSuffix: true })}</p>
                  </div>
                </div>
              </button>
            )) : <p className="px-4 py-8 text-center text-[13px] text-muted">You're all caught up.</p>}
          </div>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

export function AppShell({ children }: { children: ReactNode }) {
  const { user, logout, can } = useAuth();
  const [dark, setDark] = useTheme();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [assistantOpen, setAssistantOpen] = useState(false);
  const [askQuery, setAskQuery] = useState<string | null>(null);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const location = useLocation();
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") { e.preventDefault(); setPaletteOpen((o) => !o); }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);
  const nav = useQuery({ queryKey: ["navigation"], queryFn: () => api<NavItem[]>("/platform/navigation"), staleTime: 60_000 });
  useEffect(() => setMobileOpen(false), [location.pathname]);
  const approverStatus = useApproverStatus(can("leave.self") && !can("leave.team.decide", "leave.org.decide"));
  const items = useMemo(() => {
    const list = nav.data ?? [];
    if (!approverStatus.data?.approver || list.some((i) => i.path === "/leave/approvals")) return list;
    return [...list, { id: "approvals", label: "Approve requests", path: "/leave/approvals", icon: "Inbox", section: "Manage", order: 100, moduleId: "hr.leave" }];
  }, [nav.data, approverStatus.data]);

  return (
    <div className="flex h-full">
      <a href="#main" className="sr-only focus:not-sr-only focus:fixed focus:left-3 focus:top-3 focus:z-[60] focus:rounded-md focus:bg-surface focus:px-3 focus:py-2">Skip to content</a>
      <aside className="hidden w-60 shrink-0 border-r border-border bg-surface lg:block"><Sidebar items={items} /></aside>

      <AnimatePresence>
        {mobileOpen && (
          <>
            <motion.div className="fixed inset-0 z-40 bg-black/40 lg:hidden" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} onClick={() => setMobileOpen(false)} />
            <motion.aside className="fixed inset-y-0 left-0 z-50 w-72 border-r border-border bg-surface shadow-pop lg:hidden"
              initial={{ x: "-100%" }} animate={{ x: 0 }} exit={{ x: "-100%" }} transition={{ duration: 0.25, ease: ease.out }} aria-label="Navigation drawer">
              <button className="absolute right-3 top-3.5 rounded-md p-1.5 text-muted hover:bg-surface-2" onClick={() => setMobileOpen(false)} aria-label="Close navigation"><X className="h-4 w-4" /></button>
              <Sidebar items={items} onNavigate={() => setMobileOpen(false)} />
            </motion.aside>
          </>
        )}
      </AnimatePresence>

      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-30 flex h-14 items-center gap-2 border-b border-border bg-surface/80 px-4 backdrop-blur-md sm:px-6">
          <Button variant="ghost" size="icon" className="lg:hidden" aria-label="Open navigation" onClick={() => setMobileOpen(true)}><Menu /></Button>
          <button onClick={() => setPaletteOpen(true)} aria-label="Search pages and actions (Ctrl+K)"
            className="flex h-9 min-w-0 flex-1 items-center gap-2 rounded-lg border border-border bg-surface-2/60 px-3 text-left text-[13px] text-subtle transition-colors hover:border-primary/40 hover:text-muted sm:max-w-sm">
            <Search className="h-4 w-4 shrink-0" /><span className="truncate">What do you want to do?</span>
            <kbd className="ml-auto hidden rounded border border-border px-1.5 font-mono text-[10.5px] sm:inline">Ctrl K</kbd>
          </button>
          <div className="hidden flex-1 sm:block" />
          {can("ai.assistant.use") && (
            <Button variant="secondary" size="sm" onClick={() => setAssistantOpen(true)} className="gap-1.5">
              <Sparkles className="text-primary" /> <span className="hidden sm:inline">Ask Copilot</span>
            </Button>
          )}
          {can("notification.self") && <Notifications />}
          <Button variant="ghost" size="icon" aria-label={dark ? "Switch to light theme" : "Switch to dark theme"} onClick={() => setDark(!dark)}>
            {dark ? <Sun /> : <Moon />}
          </Button>
          <DropdownMenu.Root>
            <DropdownMenu.Trigger asChild>
              <button className="ml-1 flex items-center gap-2 rounded-lg p-1 pr-2 hover:bg-surface-2" aria-label="Account menu">
                <span className="grid h-7 w-7 place-items-center rounded-full bg-primary-soft text-[11px] font-semibold text-primary">{initials(user?.displayName ?? "?")}</span>
                <span className="hidden text-left leading-tight sm:block"><span className="block text-[13px] font-medium">{user?.displayName}</span><span className="block text-[11px] text-muted">{primaryRole(user?.roles)}</span></span>
              </button>
            </DropdownMenu.Trigger>
            <DropdownMenu.Portal>
              <DropdownMenu.Content align="end" sideOffset={6} className="z-50 min-w-[220px] rounded-xl border border-border bg-surface p-1 shadow-pop">
                <div className="px-3 py-2">
                  <p className="text-[13px] font-medium">{user?.displayName}</p>
                  <p className="text-[12px] text-muted">{user?.email}</p>
                  <p className="mt-1 text-[11px] text-subtle">{primaryRole(user?.roles)}</p>
                </div>
                <DropdownMenu.Separator className="my-1 h-px bg-border" />
                <DropdownMenu.Item onSelect={() => logout()} className="flex cursor-pointer items-center gap-2 rounded-lg px-3 py-2 text-[13px] outline-none data-[highlighted]:bg-surface-2">
                  <LogOut className="h-4 w-4" /> Sign out
                </DropdownMenu.Item>
              </DropdownMenu.Content>
            </DropdownMenu.Portal>
          </DropdownMenu.Root>
        </header>
        <main id="main" className="scrollbar-thin flex-1 overflow-y-auto">
          <div className="mx-auto w-full max-w-[1200px] px-4 pb-24 pt-6 sm:px-6 lg:py-8">{children}</div>
        </main>
        <MobileTabBar onAsk={() => setAssistantOpen(true)} />
      </div>
      <CommandPalette open={paletteOpen} onOpenChange={setPaletteOpen} nav={items} onAsk={(q) => { setAskQuery(q); setAssistantOpen(true); }} />
      {can("ai.assistant.use") && <AssistantPanel open={assistantOpen} initialQuestion={askQuery}
        onOpenChange={(o) => { setAssistantOpen(o); if (!o) setAskQuery(null); }} />}
    </div>
  );
}

/** Thumb-reachable shortcuts on phones for the most common tasks. */
function MobileTabBar({ onAsk }: { onAsk: () => void }) {
  const { can } = useAuth();
  const location = useLocation();
  const tabs: { label: string; to?: string; icon: ReactNode; onClick?: () => void }[] = [{ label: "Home", to: "/", icon: <Home /> }];
  if (can("leave.self")) {
    tabs.push({ label: "Apply", to: "/leave/requests?apply=1", icon: <CalendarPlus /> });
    tabs.push({ label: "Requests", to: "/leave/requests", icon: <ListChecks /> });
  }
  const approver = useApproverStatus(can("leave.self") && !can("leave.team.decide", "leave.org.decide")).data?.approver;
  if (can("leave.team.decide", "leave.org.decide") || approver) tabs.push({ label: "Approvals", to: "/leave/approvals", icon: <Bell /> });
  else if (can("leave.self")) tabs.push({ label: "Calendar", to: "/leave/calendar", icon: <CalendarDays /> });
  if (can("ai.assistant.use")) tabs.push({ label: "Ask", icon: <Sparkles />, onClick: onAsk });
  if (tabs.length < 3) return null;
  return (
    <nav aria-label="Shortcuts" className="fixed inset-x-0 bottom-0 z-30 border-t border-border bg-surface/95 pb-[env(safe-area-inset-bottom)] backdrop-blur-md lg:hidden">
      <ul className="mx-auto flex max-w-md">
        {tabs.slice(0, 5).map((t) => {
          const active = t.to && (t.to === "/" ? location.pathname === "/" : location.pathname + location.search === t.to || (t.to === "/leave/requests" && location.pathname === t.to && !location.search));
          const cls = cn("flex w-full flex-col items-center gap-0.5 py-2 text-[11px] font-medium [&_svg]:h-5 [&_svg]:w-5", active ? "text-primary" : "text-muted");
          return (
            <li key={t.label} className="flex-1">
              {t.to ? <NavLink to={t.to} className={cls}>{t.icon}{t.label}</NavLink>
                : <button onClick={t.onClick} className={cls}>{t.icon}{t.label}</button>}
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
