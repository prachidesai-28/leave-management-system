package com.hrp.platform.modules;

import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.events.EventPublisher;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.RolePermissionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Discovers installed modules (Spring beans implementing {@link HrModule}), validates dependencies
 * and versions, registers permissions, and manages activation state. Deactivation never deletes data.
 */
@Service
public class ModuleRegistryService implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ModuleRegistryService.class);

    private final Map<String, HrModule> installed;
    private final ModuleRegistrationRepository repository;
    private final ModuleStateService state;
    private final JdbcTemplate jdbc;
    private final RolePermissionService rolePermissions;
    private final EventPublisher events;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ModuleRegistryService(List<HrModule> modules, ModuleRegistrationRepository repository, ModuleStateService state,
                                 JdbcTemplate jdbc, RolePermissionService rolePermissions, EventPublisher events,
                                 AuditService audit, PlatformTransactionManager txManager, Clock clock) {
        this.installed = modules.stream().collect(Collectors.toMap(m -> m.descriptor().id(), Function.identity(),
                (a, b) -> { throw new IllegalStateException("Duplicate module id " + a.descriptor().id()); }, LinkedHashMap::new));
        this.repository = repository;
        this.state = state;
        this.jdbc = jdbc;
        this.rolePermissions = rolePermissions;
        this.events = events;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    @Override
    public void afterSingletonsInstantiated() {
        tx.executeWithoutResult(s -> synchronize());
        state.refresh();
        rolePermissions.invalidate();
    }

    /** Reconciles packaged modules with persisted registrations. Safe to run on every startup. */
    void synchronize() {
        Instant now = clock.instant();
        Map<String, ModuleRegistration> existing = repository.findAll().stream()
                .collect(Collectors.toMap(ModuleRegistration::getModuleId, Function.identity()));

        for (HrModule module : installed.values()) {
            ModuleDescriptor d = module.descriptor();
            SemVer.parse(d.version());
            ModuleRegistration reg = existing.get(d.id());
            boolean isNew = reg == null;
            String previousVersion = isNew ? null : reg.getVersion();
            if (isNew) reg = new ModuleRegistration(d.id());
            reg.applyDescriptor(d);
            reg.markInstalled(now);

            List<String> problems = dependencyProblems(d, true);
            if (!problems.isEmpty()) {
                reg.setStatus(ModuleRegistration.Status.FAILED, String.join("; ", problems), now);
                log.error("Module {} failed validation: {}", d.id(), problems);
            } else if (isNew || reg.getStatus() == ModuleRegistration.Status.PLANNED) {
                reg.setStatus(d.defaultActive() || d.kind() == ModuleDescriptor.ModuleKind.CORE
                        ? ModuleRegistration.Status.ACTIVE : ModuleRegistration.Status.INACTIVE, null, now);
            } else if (reg.getStatus() == ModuleRegistration.Status.FAILED) {
                // Previously failed but now valid: return to inactive; an administrator re-activates explicitly.
                reg.setStatus(d.kind() == ModuleDescriptor.ModuleKind.CORE ? ModuleRegistration.Status.ACTIVE
                        : ModuleRegistration.Status.INACTIVE, null, now);
            }
            repository.saveAndFlush(reg);

            jdbc.update("delete from module_dependency where module_id = ?", d.id());
            for (ModuleDescriptor.Dependency dep : d.dependencies()) {
                jdbc.update("insert into module_dependency (module_id, depends_on, version_range) values (?, ?, ?)",
                        d.id(), dep.moduleId(), dep.versionRange());
            }
            for (ModuleDescriptor.PermissionDefinition p : d.permissions()) {
                jdbc.update("""
                        insert into permission (code, module_id, description, sensitive) values (?, ?, ?, ?)
                        on conflict (code) do update set module_id = excluded.module_id, description = excluded.description,
                            sensitive = excluded.sensitive""", p.code(), d.id(), p.description(), p.sensitive());
            }
            if (previousVersion != null && !previousVersion.equals(d.version())) {
                audit.recordSystem(null, "module.upgraded", "module", d.id(), Map.of("from", previousVersion, "to", d.version()));
            }
        }

        for (PlannedModuleCatalog.PlannedModule p : PlannedModuleCatalog.MODULES) {
            if (installed.containsKey(p.id())) continue;
            ModuleRegistration reg = existing.get(p.id());
            if (reg == null) {
                reg = new ModuleRegistration(p.id());
                reg.applyDescriptor(new ModuleDescriptor(p.id(), p.name(), "0.0.0", "v1", ModuleDescriptor.ModuleKind.PLANNED,
                        p.description(), false, List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
                reg.setStatus(ModuleRegistration.Status.PLANNED, null, now);
                repository.save(reg);
            }
        }

        // Registrations whose package is no longer present keep their data but cannot stay active.
        for (ModuleRegistration reg : existing.values()) {
            boolean planned = PlannedModuleCatalog.MODULES.stream().anyMatch(p -> p.id().equals(reg.getModuleId()));
            if (!installed.containsKey(reg.getModuleId()) && !planned && reg.getStatus() != ModuleRegistration.Status.INACTIVE) {
                reg.setStatus(ModuleRegistration.Status.INACTIVE, "Module package is not installed", now);
                repository.save(reg);
            }
        }
    }

    /** Dependency and version-compatibility checks. When {@code packagingOnly}, activation state is ignored. */
    List<String> dependencyProblems(ModuleDescriptor d, boolean packagingOnly) {
        List<String> problems = new ArrayList<>();
        for (ModuleDescriptor.Dependency dep : d.dependencies()) {
            HrModule target = installed.get(dep.moduleId());
            if (target == null) {
                problems.add("Missing dependency " + dep.moduleId());
                continue;
            }
            SemVer v = SemVer.parse(target.descriptor().version());
            if (!v.satisfies(dep.versionRange())) {
                problems.add("Dependency " + dep.moduleId() + " version " + v + " does not satisfy " + dep.versionRange());
            }
            if (!packagingOnly && !state.isActive(dep.moduleId())) {
                problems.add("Dependency " + dep.moduleId() + " is not active");
            }
        }
        if (hasCycle(d.id(), new HashSet<>())) problems.add("Circular module dependency detected");
        return problems;
    }

    private boolean hasCycle(String id, Set<String> path) {
        if (!path.add(id)) return true;
        HrModule m = installed.get(id);
        if (m != null) {
            for (ModuleDescriptor.Dependency dep : m.descriptor().dependencies()) {
                if (hasCycle(dep.moduleId(), new HashSet<>(path))) return true;
            }
        }
        return false;
    }

    public List<ModuleRegistration> registrations() {
        return repository.findAll().stream().sorted(Comparator.comparing(ModuleRegistration::getKind)
                .thenComparing(ModuleRegistration::getModuleId)).toList();
    }

    public Optional<HrModule> installedModule(String id) {
        return Optional.ofNullable(installed.get(id));
    }

    public Collection<HrModule> installedModules() {
        return installed.values();
    }

    /** Active modules that declare a dependency on {@code moduleId}. */
    public List<String> activeDependents(String moduleId) {
        return installed.values().stream()
                .filter(m -> state.isActive(m.descriptor().id()))
                .filter(m -> m.descriptor().dependencies().stream().anyMatch(dep -> dep.moduleId().equals(moduleId)))
                .map(m -> m.descriptor().id()).sorted().toList();
    }

    @Transactional
    public ModuleRegistration activate(CurrentUser actor, String moduleId) {
        ModuleRegistration reg = repository.findById(moduleId).orElseThrow(() -> ApiException.notFound("Module"));
        if (reg.getStatus() == ModuleRegistration.Status.PLANNED) {
            throw ApiException.unprocessable("MODULE_NOT_INSTALLED", "This module is planned and has no installed package");
        }
        HrModule module = installed.get(moduleId);
        if (module == null) throw ApiException.unprocessable("MODULE_NOT_INSTALLED", "The module package is not installed");
        if (reg.getStatus() == ModuleRegistration.Status.ACTIVE) return reg;

        List<String> problems = new ArrayList<>(dependencyProblems(module.descriptor(), false));
        problems.addAll(module.validateConfiguration());
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MODULE_ACTIVATION_BLOCKED",
                    "The module cannot be activated", List.of(), Map.of("problems", problems));
        }
        reg.setStatus(ModuleRegistration.Status.ACTIVE, null, clock.instant());
        repository.save(reg);
        audit.record(actor, "module.activated", "module", moduleId, Map.of("version", reg.getVersion()));
        events.publish("module.activated", 1, "platform.modules", actor.organizationId(), "module", moduleId,
                Map.of("moduleId", moduleId, "version", reg.getVersion()));
        afterCommitRefresh();
        return reg;
    }

    @Transactional
    public ModuleRegistration deactivate(CurrentUser actor, String moduleId) {
        ModuleRegistration reg = repository.findById(moduleId).orElseThrow(() -> ApiException.notFound("Module"));
        HrModule module = installed.get(moduleId);
        if (module != null && module.descriptor().kind() == ModuleDescriptor.ModuleKind.CORE) {
            throw ApiException.unprocessable("MODULE_IS_CORE", "Core platform modules cannot be deactivated");
        }
        if (reg.getStatus() != ModuleRegistration.Status.ACTIVE) return reg;
        List<String> dependents = activeDependents(moduleId);
        if (!dependents.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "MODULE_IN_USE",
                    "Active modules depend on this module. Deactivate them first.", List.of(), Map.of("dependents", dependents));
        }
        reg.setStatus(ModuleRegistration.Status.INACTIVE, null, clock.instant());
        repository.save(reg);
        audit.record(actor, "module.deactivated", "module", moduleId, Map.of("dataRetained", true));
        events.publish("module.deactivated", 1, "platform.modules", actor.organizationId(), "module", moduleId,
                Map.of("moduleId", moduleId));
        afterCommitRefresh();
        return reg;
    }

    private void afterCommitRefresh() {
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        state.refresh();
                    }
                });
    }
}
