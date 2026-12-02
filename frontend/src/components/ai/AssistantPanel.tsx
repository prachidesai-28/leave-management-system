import { Dialog } from "../ui/dialog";
import { Conversation } from "./Conversation";

/** Compact floating entry point to the Copilot (right drawer). */
export function AssistantPanel({ open, onOpenChange, initialQuestion }: { open: boolean; onOpenChange: (o: boolean) => void; initialQuestion?: string | null }) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange} side="right" title="HR Copilot" description="Grounded in your authorized data. It can prepare actions, never perform them without you." className="max-w-md">
      <div className="flex h-[calc(100vh-120px)] flex-col">
        <Conversation compact initialQuestion={initialQuestion} onNavigate={() => onOpenChange(false)} />
      </div>
    </Dialog>
  );
}
