import { Badge } from "./ui/primitives";
import type { LeaveStatus } from "@/lib/types";

const tone: Record<LeaveStatus, "neutral" | "primary" | "success" | "warning" | "danger"> = {
  DRAFT: "neutral", PENDING: "warning", APPROVED: "success", REJECTED: "danger", CANCELLED: "neutral",
};

export function StatusBadge({ status }: { status: LeaveStatus }) {
  return <Badge tone={tone[status]}>{status.charAt(0) + status.slice(1).toLowerCase()}</Badge>;
}

/** Leave type label in plain words ("Casual Leave"), with the short code as a secondary hint. */
export function TypeChip({ code, color, name }: { code: string; color: string; name?: string }) {
  return (
    <span className="inline-flex items-center gap-1.5 whitespace-nowrap text-[12px] font-medium" title={name ? `${name} (${code})` : code}>
      <span className="h-2 w-2 shrink-0 rounded-full" style={{ background: color }} aria-hidden />
      {name ?? code}{name && <span className="font-normal text-subtle">{code}</span>}
    </span>
  );
}

export function portionLabel(start: string, end: string, sp: string, ep: string, hours?: number | null) {
  if (hours != null) return `${hours} hour${Number(hours) === 1 ? "" : "s"}`;
  if (start === end) return sp === "FULL" ? "Full day" : sp === "FIRST_HALF" ? "First half" : "Second half";
  const parts = [];
  if (sp === "SECOND_HALF") parts.push("starts 2nd half");
  if (ep === "FIRST_HALF") parts.push("ends 1st half");
  return parts.length ? parts.join(", ") : "Full days";
}
