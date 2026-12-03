package com.hrp.hr.employees.web;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.employees.domain.Department;
import com.hrp.hr.employees.domain.EmployeeProfileRepository;
import com.hrp.hr.employees.service.EmployeeService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.common.PageResponse;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class EmployeeController {

    private final EmployeeService service;
    private final EmployeeDirectory directory;
    private final EmployeeProfileRepository repository;
    private final CurrentUserProvider users;

    public EmployeeController(EmployeeService service, EmployeeDirectory directory, EmployeeProfileRepository repository,
                              CurrentUserProvider users) {
        this.service = service;
        this.directory = directory;
        this.repository = repository;
        this.users = users;
    }

    public record EmployeeRequest(
            @NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9._-]+$") String employeeCode,
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @NotBlank @Email @Size(max = 254) String email,
            @Size(max = 150) String jobTitle,
            UUID departmentId,
            UUID managerId,
            @NotNull LocalDate joinDate,
            LocalDate exitDate,
            @Size(max = 128) String initialPassword,
            Long version,
            @Pattern(regexp = "^(FEMALE|MALE|OTHER)?$") String gender,
            @Size(max = 60) String location) {
        EmployeeService.EmployeeInput toInput() {
            return new EmployeeService.EmployeeInput(employeeCode, firstName, lastName, email, jobTitle, departmentId, managerId,
                    joinDate, exitDate, initialPassword, gender, location);
        }
    }

    public record EmployeeView(EmployeeRef employee, long version) {}

    public record DeactivateRequest(LocalDate exitDate) {}

    public record DepartmentRequest(@NotBlank @Size(max = 30) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String code,
                                    @NotBlank @Size(max = 150) String name, UUID parentId) {}

    public record DepartmentUpdate(@NotBlank @Size(max = 150) String name, boolean active, long version) {}

    public record DepartmentView(UUID id, String code, String name, UUID parentId, boolean active, long version) {}

    /** Distinct work locations, for location pickers (employee form, location holidays). */
    @GetMapping("/employees/locations")
    public List<String> locations() {
        return directory.locations(users.get().organizationId());
    }

    @GetMapping("/employees")
    public PageResponse<EmployeeRef> search(@RequestParam(required = false) UUID departmentId,
                                            @RequestParam(required = false) @Pattern(regexp = "ACTIVE|INACTIVE") String status,
                                            @RequestParam(required = false) @Size(max = 100) String q,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(required = false) Integer size) {
        CurrentUser user = users.get();
        Page<EmployeeRef> result = service.search(user, departmentId, status, q == null || q.isBlank() ? null : q.trim(),
                Math.max(0, page), PageResponse.clampSize(size));
        return PageResponse.of(result, e -> e);
    }

    @GetMapping("/employees/me")
    public EmployeeView me() {
        CurrentUser user = users.get();
        if (user.employeeId() == null) throw ApiException.notFound("Employee profile");
        return view(service.get(user, user.employeeId()));
    }

    @GetMapping("/employees/{id}")
    public EmployeeView get(@PathVariable UUID id) {
        return view(service.get(users.get(), id));
    }

    @PostMapping("/employees")
    @ResponseStatus(HttpStatus.CREATED)
    public EmployeeView create(@Valid @RequestBody EmployeeRequest body) {
        return view(service.create(users.require(Permissions.EMPLOYEE_MANAGE), body.toInput()));
    }

    @PutMapping("/employees/{id}")
    public EmployeeView update(@PathVariable UUID id, @Valid @RequestBody EmployeeRequest body) {
        if (body.version() == null) throw ApiException.badRequest("VERSION_REQUIRED", "version is required for updates");
        return view(service.update(users.require(Permissions.EMPLOYEE_MANAGE), id, body.toInput(), body.version()));
    }

    @PostMapping("/employees/{id}/deactivate")
    public EmployeeView deactivate(@PathVariable UUID id, @RequestBody(required = false) DeactivateRequest body) {
        return view(service.deactivate(users.require(Permissions.EMPLOYEE_MANAGE), id, body == null ? null : body.exitDate()));
    }

    @GetMapping("/departments")
    public List<DepartmentView> departments() {
        CurrentUser user = users.get();
        return directory.departments(user.organizationId()).stream()
                .map(d -> new DepartmentView(d.id(), d.code(), d.name(), null, d.active(), 0)).toList();
    }

    @PostMapping("/departments")
    @ResponseStatus(HttpStatus.CREATED)
    public DepartmentView createDepartment(@Valid @RequestBody DepartmentRequest body) {
        Department d = service.createDepartment(users.require(Permissions.EMPLOYEE_MANAGE), body.code(), body.name(), body.parentId());
        return new DepartmentView(d.getId(), d.getCode(), d.getName(), d.getParentId(), d.isActive(), d.getVersion());
    }

    @PutMapping("/departments/{id}")
    public DepartmentView updateDepartment(@PathVariable UUID id, @Valid @RequestBody DepartmentUpdate body) {
        Department d = service.updateDepartment(users.require(Permissions.EMPLOYEE_MANAGE), id, body.name(), body.active(), body.version());
        return new DepartmentView(d.getId(), d.getCode(), d.getName(), d.getParentId(), d.isActive(), d.getVersion());
    }

    private EmployeeView view(EmployeeRef ref) {
        long version = repository.findById(ref.id()).map(e -> e.getVersion()).orElse(0L);
        return new EmployeeView(ref, version);
    }
}
