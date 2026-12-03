import {
  Banknote, BarChart3, Blocks, BookOpen, Bot, CalendarCheck, CalendarDays, CalendarPlus, Circle, House, Inbox, Upload, LayoutDashboard, Plug, Scale, ScrollText,
  Settings2, ShieldAlert, Sparkles, UserCog, Users, UsersRound, type LucideIcon,
} from "lucide-react";

/** Allowlist mapping of icon names sent by module navigation descriptors. */
const icons: Record<string, LucideIcon> = {
  Banknote, BarChart3, Blocks, BookOpen, Bot, CalendarCheck, CalendarDays, CalendarPlus, House, Inbox, Upload, LayoutDashboard, Plug, Scale, ScrollText, Settings2,
  ShieldAlert, Sparkles, UserCog, Users, UsersRound,
};

export function NavIcon({ name, className }: { name: string; className?: string }) {
  const I = icons[name] ?? Circle;
  return <I className={className} aria-hidden />;
}
