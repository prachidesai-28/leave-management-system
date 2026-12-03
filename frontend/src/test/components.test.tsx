import { describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { ChecksList } from "@/components/leave/ApplyLeaveDialog";
import { ConfirmDialog } from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { StatusBadge, portionLabel } from "@/components/StatusBadge";
import { fmtDays, fmtRange } from "@/lib/utils";

describe("formatting", () => {
  it("formats half days and ranges", () => {
    expect(fmtDays(0.5)).toBe("0.5");
    expect(fmtDays("3.00")).toBe("3");
    expect(fmtDays(0.25)).toBe("0.25");
    expect(fmtDays(1.75)).toBe("1.75");
    expect(fmtRange("2026-10-21", "2026-10-21")).toBe("Wed, 21 Oct 2026");
    expect(fmtRange("2026-12-28", "2027-01-05")).toBe("28 Dec 2026 – 5 Jan 2027");
    expect(portionLabel("2026-10-21", "2026-10-21", "FIRST_HALF", "FIRST_HALF")).toBe("First half");
    expect(portionLabel("2026-10-21", "2026-10-23", "SECOND_HALF", "FIRST_HALF")).toBe("starts 2nd half, ends 1st half");
  });
});

describe("policy checks", () => {
  it("labels each result for assistive technology", () => {
    render(<ChecksList checks={[
      { code: "SUFFICIENT_BALANCE", status: "FAIL", message: "Insufficient CL balance" },
      { code: "DOCUMENT_REQUIRED", status: "WARN", message: "Attach a certificate" },
      { code: "DATES_VALID", status: "PASS", message: "Dates are valid" },
    ]} />);
    expect(screen.getByText("Insufficient CL balance")).toBeInTheDocument();
    expect(screen.getByLabelText("FAIL")).toBeInTheDocument();
    expect(screen.getByLabelText("WARN")).toBeInTheDocument();
    expect(screen.getByLabelText("PASS")).toBeInTheDocument();
  });

  it("renders readable status badges", () => {
    render(<StatusBadge status="PENDING" />);
    expect(screen.getByText("Pending")).toBeInTheDocument();
  });
});

describe("accessible dialogs and buttons", () => {
  it("confirm dialog is a labelled modal that closes with Escape", async () => {
    const onOpenChange = vi.fn();
    const onConfirm = vi.fn();
    render(<ConfirmDialog open onOpenChange={onOpenChange} title="Approve this request?" confirmLabel="Approve" onConfirm={onConfirm} />);
    const dialog = screen.getByRole("dialog");
    expect(dialog).toHaveAccessibleName("Approve this request?");
    await userEvent.click(screen.getByRole("button", { name: "Approve" }));
    expect(onConfirm).toHaveBeenCalledOnce();
    await userEvent.keyboard("{Escape}");
    expect(onOpenChange).toHaveBeenCalledWith(false);
  });

  it("a loading button is disabled to prevent double submission", async () => {
    const onClick = vi.fn();
    render(<Button loading onClick={onClick}>Submit request</Button>);
    const btn = screen.getByRole("button", { name: /submit request/i });
    expect(btn).toBeDisabled();
    expect(btn).toHaveAttribute("aria-busy", "true");
    await userEvent.click(btn);
    expect(onClick).not.toHaveBeenCalled();
  });
});
