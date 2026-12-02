package com.hrp.hr.employees.web;

import com.hrp.hr.employees.service.HrAppointmentService;
import com.hrp.platform.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Super Admin only: appoint or remove department HR accounts. */
@RestController
@RequestMapping("/api/v1/hr-appointments")
public class HrAppointmentController {

    private final HrAppointmentService service;
    private final CurrentUserProvider users;

    public HrAppointmentController(HrAppointmentService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    public record AppointRequest(@NotNull UUID employeeId, @NotNull UUID departmentId,
                                 @Email @Size(max = 254) String loginEmail, @Size(max = 128) String password) {}

    @GetMapping
    public List<HrAppointmentService.Appointment> list() {
        return service.list(users.get());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public HrAppointmentService.Appointment appoint(@Valid @RequestBody AppointRequest body) {
        return service.appoint(users.get(), new HrAppointmentService.AppointInput(body.employeeId(), body.departmentId(),
                body.loginEmail(), body.password()));
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID userId) {
        service.remove(users.get(), userId);
    }
}
