import type { ReactNode } from "react";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { AnimatePresence, motion } from "motion/react";
import { X } from "lucide-react";
import { cn } from "@/lib/utils";
import { ease } from "@/lib/motion";
import { Button } from "./button";

interface DialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: ReactNode;
  description?: ReactNode;
  children: ReactNode;
  footer?: ReactNode;
  side?: "center" | "right";
  className?: string;
}

/** Accessible dialog (focus trap, Esc, aria) with a centered or right-drawer presentation. */
export function Dialog({ open, onOpenChange, title, description, children, footer, side = "center", className }: DialogProps) {
  return (
    <DialogPrimitive.Root open={open} onOpenChange={onOpenChange}>
      <AnimatePresence>
        {open && (
          <DialogPrimitive.Portal forceMount>
            <DialogPrimitive.Overlay asChild forceMount>
              <motion.div className="fixed inset-0 z-50 bg-black/40 backdrop-blur-[2px]" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.18 }} />
            </DialogPrimitive.Overlay>
            <DialogPrimitive.Content asChild forceMount>
              <motion.div
                className={cn(
                  "fixed z-50 flex flex-col border border-border bg-surface shadow-pop focus:outline-none",
                  side === "center"
                    ? "left-1/2 top-1/2 max-h-[90vh] w-[calc(100vw-2rem)] max-w-lg rounded-2xl"
                    : "right-0 top-0 h-full w-full max-w-xl rounded-l-2xl",
                  className,
                )}
                initial={side === "center" ? { opacity: 0, scale: 0.97, y: "-48%", x: "-50%" } : { x: "100%" }}
                animate={side === "center" ? { opacity: 1, scale: 1, y: "-50%", x: "-50%" } : { x: 0 }}
                exit={side === "center" ? { opacity: 0, scale: 0.98, y: "-49%", x: "-50%" } : { x: "100%" }}
                transition={{ duration: 0.24, ease: ease.out }}
              >
                <div className="flex items-start justify-between gap-4 border-b border-border px-5 py-4">
                  <div>
                    <DialogPrimitive.Title className="text-base font-semibold tracking-tight">{title}</DialogPrimitive.Title>
                    {description ? (
                      <DialogPrimitive.Description className="mt-0.5 text-[13px] text-muted">{description}</DialogPrimitive.Description>
                    ) : (
                      <DialogPrimitive.Description className="sr-only">Dialog</DialogPrimitive.Description>
                    )}
                  </div>
                  <DialogPrimitive.Close asChild>
                    <Button variant="ghost" size="icon" aria-label="Close"><X /></Button>
                  </DialogPrimitive.Close>
                </div>
                <div className="scrollbar-thin flex-1 overflow-y-auto px-5 py-4">{children}</div>
                {footer && <div className="flex justify-end gap-2 border-t border-border px-5 py-3">{footer}</div>}
              </motion.div>
            </DialogPrimitive.Content>
          </DialogPrimitive.Portal>
        )}
      </AnimatePresence>
    </DialogPrimitive.Root>
  );
}

/** Confirmation dialog for consequential actions. */
export function ConfirmDialog({ open, onOpenChange, title, description, confirmLabel, tone = "primary", loading, onConfirm, children }: {
  open: boolean; onOpenChange: (o: boolean) => void; title: string; description?: ReactNode; confirmLabel: string;
  tone?: "primary" | "danger"; loading?: boolean; onConfirm: () => void; children?: ReactNode;
}) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange} title={title} description={description}
      footer={<>
        <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={loading}>Cancel</Button>
        <Button variant={tone} loading={loading} onClick={onConfirm}>{confirmLabel}</Button>
      </>}>
      {children}
    </Dialog>
  );
}
