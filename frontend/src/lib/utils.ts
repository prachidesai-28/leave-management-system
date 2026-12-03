import { clsx, type ClassValue } from "clsx";
import { twMerge } from "tailwind-merge";
import { format, parseISO } from "date-fns";

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

export function fmtDate(iso: string | null | undefined, pattern = "d MMM yyyy") {
  if (!iso) return "—";
  return format(parseISO(iso), pattern);
}

export function fmtRange(start: string, end: string) {
  if (start === end) return fmtDate(start, "EEE, d MMM yyyy");
  const s = parseISO(start);
  const e = parseISO(end);
  const sameYear = s.getFullYear() === e.getFullYear();
  return `${format(s, sameYear ? "d MMM" : "d MMM yyyy")} – ${format(e, "d MMM yyyy")}`;
}

export function fmtDays(n: number | string | null | undefined) {
  const v = Number(n ?? 0);
  // Up to 2 decimals (hourly leave gives quarter days such as 0.25), without trailing zeros.
  return String(Math.round(v * 100) / 100);
}

export function initials(name: string) {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((p) => p[0]?.toUpperCase()).join("");
}

export function newIdempotencyKey() {
  return crypto.randomUUID();
}
