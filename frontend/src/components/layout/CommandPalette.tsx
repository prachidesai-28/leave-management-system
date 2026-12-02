import { useEffect, useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { AnimatePresence, motion } from "motion/react";
import { CalendarPlus, CornerDownLeft, Layers, Search, Sparkles } from "lucide-react";
import { useAuth } from "@/lib/auth";
import type { NavItem } from "@/lib/types";
import { cn } from "@/lib/utils";
import { NavIcon } from "../Icon";

interface Item { id: string; label: string; group: string; keywords: string; icon: React.ReactNode; run: () => void }

/** Plain-words search over every page and common action the user is allowed to use. */
export function CommandPalette({ open, onOpenChange, nav, onAsk }: { open: boolean; onOpenChange: (o: boolean) => void; nav: NavItem[]; onAsk: (q: string) => void }) {
  const navigate = useNavigate();
  const { can } = useAuth();
  const [query, setQuery] = useState("");
  const [active, setActive] = useState(0);
  const listRef = useRef<HTMLUListElement>(null);

  useEffect(() => { if (open) { setQuery(""); setActive(0); } }, [open]);

  const items = useMemo<Item[]>(() => {
    const go = (path: string) => () => { navigate(path); onOpenChange(false); };
    const list: Item[] = [];
    if (can("leave.self")) {
      list.push({ id: "apply", label: "Apply for leave", group: "Actions", keywords: "request time off vacation holiday sick casual earned new", icon: <CalendarPlus />, run: go("/leave/requests?apply=1") });
      list.push({ id: "combine", label: "Combine leave types", group: "Actions", keywords: "split mix several types continuous break use up lapse expiring maternity", icon: <Layers />, run: go("/leave/requests?combine=1") });
    }
    for (const n of nav) {
      list.push({ id: n.id, label: n.label, group: n.section === "Workspace" ? "Pages" : n.section, keywords: `${n.id} ${n.path} ${n.section}`, icon: <NavIcon name={n.icon} />, run: go(n.path) });
    }
    return list;
  }, [nav, can, navigate, onOpenChange]);

  const q = query.trim().toLowerCase();
  const filtered = q ? items.filter((i) => `${i.label} ${i.keywords}`.toLowerCase().includes(q)) : items;
  const askItem: Item | null = q && can("ai.assistant.use")
    ? { id: "ask", label: `Ask Copilot: "${query.trim()}"`, group: "Copilot", keywords: "", icon: <Sparkles />, run: () => { onOpenChange(false); onAsk(query.trim()); } }
    : null;
  const all = askItem ? [...filtered, askItem] : filtered;
  const safeActive = Math.min(active, Math.max(0, all.length - 1));

  const onKey = (e: React.KeyboardEvent) => {
    if (e.key === "ArrowDown") { e.preventDefault(); setActive((a) => Math.min(a + 1, all.length - 1)); }
    else if (e.key === "ArrowUp") { e.preventDefault(); setActive((a) => Math.max(a - 1, 0)); }
    else if (e.key === "Enter") { e.preventDefault(); all[safeActive]?.run(); }
  };

  useEffect(() => {
    listRef.current?.querySelector<HTMLElement>(`[data-index="${safeActive}"]`)?.scrollIntoView({ block: "nearest" });
  }, [safeActive]);

  let lastGroup = "";
  return (
    <DialogPrimitive.Root open={open} onOpenChange={onOpenChange}>
      <AnimatePresence>
        {open && (
          <DialogPrimitive.Portal forceMount>
            <DialogPrimitive.Overlay asChild forceMount>
              <motion.div className="fixed inset-0 z-50 bg-black/40 backdrop-blur-[2px]" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} />
            </DialogPrimitive.Overlay>
            <DialogPrimitive.Content asChild forceMount aria-describedby={undefined}>
              <motion.div className="fixed left-1/2 top-[12vh] z-50 w-[calc(100vw-2rem)] max-w-xl overflow-hidden rounded-2xl border border-border bg-surface shadow-pop"
                initial={{ opacity: 0, y: -8, x: "-50%", scale: 0.98 }} animate={{ opacity: 1, y: 0, x: "-50%", scale: 1 }} exit={{ opacity: 0, y: -4, x: "-50%" }}
                transition={{ duration: 0.18 }}>
                <DialogPrimitive.Title className="sr-only">Search pages and actions</DialogPrimitive.Title>
                <div className="flex items-center gap-2 border-b border-border px-4">
                  <Search className="h-4 w-4 text-subtle" aria-hidden />
                  <input autoFocus value={query} onChange={(e) => { setQuery(e.target.value); setActive(0); }} onKeyDown={onKey}
                    role="combobox" aria-expanded aria-controls="cmd-list" aria-activedescendant={all[safeActive] ? `cmd-${all[safeActive]!.id}` : undefined}
                    placeholder="Type what you want to do… e.g. apply, approvals, holidays"
                    className="h-12 flex-1 bg-transparent text-[14px] outline-none placeholder:text-subtle" />
                  <kbd className="rounded border border-border px-1.5 text-[11px] text-subtle">Esc</kbd>
                </div>
                <ul id="cmd-list" ref={listRef} role="listbox" className="scrollbar-thin max-h-[50vh] overflow-y-auto p-2">
                  {all.length === 0 && <li className="px-3 py-6 text-center text-[13px] text-muted">No matching page or action.</li>}
                  {all.map((item, i) => {
                    const header = item.group !== lastGroup ? item.group : null;
                    lastGroup = item.group;
                    return (
                      <li key={item.id} role="presentation">
                        {header && <p className="px-3 pb-1 pt-2 text-[11px] font-medium uppercase tracking-wider text-subtle">{header}</p>}
                        <button id={`cmd-${item.id}`} data-index={i} role="option" aria-selected={i === safeActive} onMouseMove={() => setActive(i)} onClick={item.run}
                          className={cn("flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-left text-[13.5px] [&_svg]:h-4 [&_svg]:w-4",
                            i === safeActive ? "bg-primary-soft text-primary" : "text-fg")}>
                          {item.icon}<span className="flex-1">{item.label}</span>
                          {i === safeActive && <CornerDownLeft className="opacity-60" aria-hidden />}
                        </button>
                      </li>
                    );
                  })}
                </ul>
              </motion.div>
            </DialogPrimitive.Content>
          </DialogPrimitive.Portal>
        )}
      </AnimatePresence>
    </DialogPrimitive.Root>
  );
}
