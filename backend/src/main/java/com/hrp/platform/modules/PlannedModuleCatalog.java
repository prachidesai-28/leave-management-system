package com.hrp.platform.modules;

import java.util.List;

/**
 * Roadmap entries shown in the module catalog as "Planned - not installed". They have no code,
 * routes or permissions and can never be activated until a real package implementing them is installed.
 */
public final class PlannedModuleCatalog {
    private PlannedModuleCatalog() {}

    public record PlannedModule(String id, String name, String description) {}

    public static final List<PlannedModule> MODULES = List.of(
            new PlannedModule("hr.attendance", "Attendance Management", "Clock-in/out, attendance devices and authorized-absence reconciliation."),
            new PlannedModule("hr.shifts", "Shift and Roster Management", "Shift patterns, rosters and swaps."),
            new PlannedModule("hr.payroll", "Payroll Management", "Payroll runs consuming finalized leave information via contract."),
            new PlannedModule("hr.recruitment", "Recruitment and ATS", "Requisitions, candidates and interview pipelines."),
            new PlannedModule("hr.onboarding", "Onboarding and Offboarding", "Checklists and provisioning workflows."),
            new PlannedModule("hr.performance", "Performance Management", "Goals, reviews and feedback cycles."),
            new PlannedModule("hr.expenses", "Expense Management", "Expense claims and reimbursements."),
            new PlannedModule("hr.learning", "Training and Learning", "Courses, enrolments and certifications."),
            new PlannedModule("hr.documents", "Document Management", "Employee document storage and e-signatures."),
            new PlannedModule("hr.assets", "Asset Management", "Asset allocation and returns.")
    );
}
