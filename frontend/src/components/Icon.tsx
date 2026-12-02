import {
  BarChart3, Blocks, BookOpen, Bot, CalendarCheck, CalendarDays, Circle, Inbox, LayoutDashboard, Plug, Scale, ScrollText,
  Settings2, ShieldAlert, Sparkles, UserCog, Users, UsersRound, type LucideIcon,
} from "lucide-react";

/** Allowlist mapping of icon names sent by module navigation descriptors. */
const icons: Record<string, LucideIcon> = {
  BarChart3, Blocks, BookOpen, Bot, CalendarCheck, CalendarDays, Inbox, LayoutDashboard, Plug, Scale, ScrollText, Settings2,
  ShieldAlert, Sparkles, UserCog, Users, UsersRound,
};

export function NavIcon({ name, className }: { name: string; className?: string }) {
  const I = icons[name] ?? Circle;
  return <I className={className} aria-hidden />;
}
