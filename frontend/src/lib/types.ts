export type LeaveStatus = "DRAFT" | "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED";
export type DayPortion = "FULL" | "FIRST_HALF" | "SECOND_HALF";

export interface Page<T> { items: T[]; page: number; size: number; totalItems: number; totalPages: number }

export interface NavItem { id: string; label: string; path: string; icon: string; section: string; order: number; moduleId: string }

export interface Balance {
  leaveTypeId: string; leaveTypeCode: string; leaveTypeName: string; color: string; year: number;
  entitled: number; consumed: number; reserved: number; available: number; policyVersion: number | null; accrualMethod: string | null;
  lapsesAtYearEnd: boolean; medical: boolean;
}

export interface LeaveTypeView { id: string; code: string; name: string; description: string | null; color: string; allowHalfDay: boolean; medical: boolean; active: boolean; version: number }

export interface RequestView {
  id: string;
  employee: { id: string; name: string; employeeCode: string; departmentId: string | null; departmentName: string | null; managerName: string | null } | null;
  leaveType: { id: string; code: string; name: string; color: string; medical: boolean };
  startDate: string; endDate: string; startPortion: DayPortion; endPortion: DayPortion;
  chargeableDays: number; chargeBreakdown: Record<string, number>; status: LeaveStatus;
  reason: string | null; reasonRestricted: boolean;
  submittedAt: string | null; decidedAt: string | null; decidedBy: string | null; decisionComment: string | null;
  cancelledAt: string | null; cancelledBy: string | null; cancellationReason: string | null; createdAt: string;
  documentCount: number; allowedActions: string[]; version: number; combinedGroupId: string | null;
}

export interface CheckView { code: string; status: "PASS" | "WARN" | "FAIL"; message: string }
export interface YearBalance { year: number; requested: number; availableBefore: number; availableAfter: number }

export interface EvaluationView {
  chargeableDays: number; byYear: Record<string, number>; calendarDays: number; nonWorkingDaysExcluded: number;
  holidaysExcluded: string[]; checks: CheckView[]; balances: YearBalance[]; valid: boolean; documentRequired: boolean;
  policyVersion: number | null; policyEffectiveFrom: string | null;
}

export interface HolidayView { id: string; date: string; name: string }

export interface Dashboard {
  today: string; year: number;
  employee: { balances: Balance[]; pending: RequestView[]; upcoming: RequestView[]; recentDecisions: RequestView[]; upcomingHolidays: HolidayView[] } | null;
  manager: { pendingApprovals: number; oldestPending: RequestView[]; outToday: string[]; upcomingAbsences14d: number; staffingConflicts14d: number; teamSize: number } | null;
  hr: { orgPending: number; overSla: number; openExceptionsBySeverity: Record<string, number>; outToday: number; approvedDaysThisMonth: Record<string, number>; approvalSlaHours: number } | null;
}

export interface CalendarEntry {
  requestId: string; employeeId: string; employeeName: string; departmentName: string | null; leaveTypeCode: string; color: string;
  startDate: string; endDate: string; startPortion: DayPortion; endPortion: DayPortion; status: LeaveStatus; own: boolean;
}

export interface CalendarView { from: string; to: string; scope: string; entries: CalendarEntry[]; holidays: HolidayView[]; workingDays: string[]; timezone: string; today: string }

export interface NotificationView { id: string; templateKey: string; title: string; body: string; link: string | null; readAt: string | null; createdAt: string }

export interface Decision { id: string; actor: string; fromStatus: string; toStatus: string; comment: string | null; at: string }
export interface DocumentMeta { id: string; leaveRequestId: string; fileName: string; contentType: string; sizeBytes: number; createdAt: string }
export interface RequestDetail { request: RequestView; history: Decision[]; documents: DocumentMeta[] }

export interface GroupDay {
  date: string; groupId: string; groupName: string; headcount: number; absent: number; absentPercent: number; present: number;
  thresholdPercent: number | null; minPresent: number | null; conflict: boolean; explanation: string; absentEmployees: string[];
}

export interface Review {
  requestId: string; employee: string; department: string | null; leaveType: string; medical: boolean; startDate: string; endDate: string;
  portions: string; chargeableDays: number; status: string; canDecide: boolean; checks: CheckView[]; balances: YearBalance[];
  staffing: GroupDay[]; missingInformation: string[]; approvedDaysThisYear: Record<string, number>; otherPendingRequests: number;
  policyVersion: number | null; outcome: string;
}

export interface ReportResult {
  reportId: string; title: string; period: Record<string, unknown>; filters: Record<string, unknown>;
  columns: { key: string; label: string; type: string }[]; rows: Record<string, unknown>[]; totals: Record<string, unknown>;
  chart: { type: string; xKey: string; series: string[] } | null; notes: string[]; generatedAt: string;
}
