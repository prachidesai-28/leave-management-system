import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { CalendarSync, Copy } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { CalendarFeedStatus, NewCalendarFeed } from "@/lib/types";
import { fmtDate } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/primitives";
import { Dialog } from "@/components/ui/dialog";

/** Private iCal link for Google Calendar, Outlook or Apple Calendar. The full link is shown only when it is created. */
export function CalendarSubscribeButton() {
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [link, setLink] = useState<string | null>(null);
  const status = useQuery({ queryKey: ["ical"], queryFn: () => api<CalendarFeedStatus>("/leave/ical"), enabled: open });
  const create = useMutation({
    mutationFn: () => api<NewCalendarFeed>("/leave/ical", { method: "POST" }),
    onSuccess: (f) => { setLink(window.location.origin + f.path); qc.invalidateQueries({ queryKey: ["ical"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const revoke = useMutation({
    mutationFn: () => api("/leave/ical", { method: "DELETE" }),
    onSuccess: () => { setLink(null); toast.success("Calendar link turned off"); qc.invalidateQueries({ queryKey: ["ical"] }); },
    onError: (e) => toast.error(errorMessage(e)),
  });
  const copy = async () => {
    if (!link) return;
    await navigator.clipboard.writeText(link);
    toast.success("Link copied");
  };
  const enabled = status.data?.enabled;
  return (
    <>
      <Button variant="secondary" onClick={() => setOpen(true)}><CalendarSync /> Subscribe</Button>
      <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (!o) setLink(null); }} title="Add leave to your calendar"
        description="Subscribe in Google Calendar, Outlook or Apple Calendar to see your leave, WFH days, holidays and (for managers) your team's approved leave."
        footer={<>
          {enabled && <Button variant="ghost" loading={revoke.isPending} onClick={() => revoke.mutate()}>Turn off link</Button>}
          <Button loading={create.isPending} onClick={() => create.mutate()}>{enabled ? "Create new link" : "Create link"}</Button>
        </>}>
        <div className="space-y-3 text-[13px]">
          {link ? (
            <>
              <div className="flex gap-2">
                <Input aria-label="Calendar link" readOnly value={link} onFocus={(e) => e.target.select()} className="font-mono text-[12px]" />
                <Button variant="secondary" onClick={copy}><Copy /> Copy</Button>
              </div>
              <p className="text-muted">Copy it now: for your safety it is not shown again. In Google Calendar use <b>Other calendars &rarr; From URL</b>; in Outlook <b>Add calendar &rarr; Subscribe from web</b>.</p>
            </>
          ) : enabled ? (
            <p className="text-muted">You have a calendar link (created {fmtDate(status.data!.createdAt)}{status.data!.lastUsedAt ? `, last read ${fmtDate(status.data!.lastUsedAt)}` : ""}). Creating a new link turns the old one off.</p>
          ) : (
            <p className="text-muted">Anyone with the link can see these dates, so keep it private. You can turn it off at any time.</p>
          )}
        </div>
      </Dialog>
    </>
  );
}
