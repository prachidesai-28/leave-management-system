import { useQuery } from "@tanstack/react-query";
import { Bot, Sparkles } from "lucide-react";
import { api } from "@/lib/api";
import { Card, PageHeader, Badge } from "@/components/ui/primitives";
import { Conversation } from "@/components/ai/Conversation";

interface Status { modelAvailable: boolean; provider: string; model: string; enabled: boolean }

export function CopilotPage() {
  const status = useQuery({ queryKey: ["ai", "status"], queryFn: () => api<Status>("/ai/status") });
  return (
    <>
      <PageHeader title="HR Copilot" description="Ask about balances, policies, approvals, staffing and reports. Every figure comes from the leave engine."
        actions={status.data && (status.data.modelAvailable
          ? <Badge tone="primary"><Sparkles className="h-3 w-3" /> {status.data.provider.toLowerCase()} · {status.data.model}</Badge>
          : <Badge tone="neutral"><Bot className="h-3 w-3" /> Deterministic mode (no AI provider)</Badge>)} />
      <Card className="flex h-[calc(100vh-220px)] min-h-[480px] flex-col p-4 sm:p-5">
        <Conversation />
      </Card>
    </>
  );
}
