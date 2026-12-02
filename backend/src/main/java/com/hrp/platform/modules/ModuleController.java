package com.hrp.platform.modules;

import com.hrp.platform.events.EventDispatcher;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/v1/platform")
public class ModuleController {

    private final ModuleRegistryService registry;
    private final ModuleStateService state;
    private final CurrentUserProvider users;
    private final EventDispatcher dispatcher;
    private final JdbcTemplate jdbc;

    public ModuleController(ModuleRegistryService registry, ModuleStateService state, CurrentUserProvider users,
                            EventDispatcher dispatcher, JdbcTemplate jdbc) {
        this.registry = registry;
        this.state = state;
        this.users = users;
        this.dispatcher = dispatcher;
        this.jdbc = jdbc;
    }

    public record ModuleView(String id, String name, String version, String apiVersion, String kind, String status,
                             String description, String failureReason, Instant installedAt, Instant activatedAt,
                             List<ModuleDescriptor.Dependency> dependencies, List<String> dependents,
                             List<ModuleDescriptor.PermissionDefinition> permissions, List<String> publishedEvents,
                             List<String> consumedEvents, HrModule.ModuleHealth health) {}

    public record NavItem(String id, String label, String path, String icon, String section, int order, String moduleId) {}

    @GetMapping("/navigation")
    public List<NavItem> navigation() {
        CurrentUser user = users.get();
        List<NavItem> items = new ArrayList<>();
        for (HrModule m : registry.installedModules()) {
            ModuleDescriptor d = m.descriptor();
            if (!state.isActive(d.id())) continue;
            for (ModuleDescriptor.NavigationEntry n : d.navigation()) {
                if (n.anyPermission().isEmpty() || n.anyPermission().stream().anyMatch(user::has)) {
                    items.add(new NavItem(n.id(), n.label(), n.path(), n.icon(), n.section(), n.order(), d.id()));
                }
            }
        }
        items.sort(Comparator.comparingInt(NavItem::order));
        return items;
    }

    /** Active module ids, so the frontend can hide features of inactive modules. */
    @GetMapping("/modules/active")
    public Set<String> activeModules() {
        users.get();
        return new TreeSet<>(state.activeModules());
    }

    @GetMapping("/modules")
    public List<ModuleView> modules() {
        users.require(Permissions.MODULE_MANAGE);
        return registry.registrations().stream().map(this::view).toList();
    }

    @PostMapping("/modules/{id}/activate")
    public ModuleView activate(@PathVariable String id) {
        CurrentUser user = users.require(Permissions.MODULE_MANAGE);
        return view(registry.activate(user, id));
    }

    @PostMapping("/modules/{id}/deactivate")
    public ModuleView deactivate(@PathVariable String id) {
        CurrentUser user = users.require(Permissions.MODULE_MANAGE);
        return view(registry.deactivate(user, id));
    }

    public record DeliveryView(UUID id, UUID eventId, String eventType, String consumerId, String status, int attempts,
                               String lastError, Instant nextAttemptAt, Instant occurredAt) {}

    @GetMapping("/events/deliveries")
    public List<DeliveryView> deliveries(@RequestParam(required = false) String status) {
        users.require(Permissions.PLATFORM_HEALTH_READ);
        String filter = status == null ? null : status.toUpperCase(Locale.ROOT);
        return jdbc.query("""
                select d.id, d.event_id, e.event_type, d.consumer_id, d.status, d.attempts, d.last_error, d.next_attempt_at, e.occurred_at
                from event_delivery d join event_outbox e on e.id = d.event_id
                where (cast(? as varchar) is null or d.status = ?) order by e.occurred_at desc limit 200""",
                (rs, i) -> new DeliveryView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7),
                        rs.getTimestamp(8).toInstant(), rs.getTimestamp(9).toInstant()), filter, filter);
    }

    @PostMapping("/events/deliveries/{id}/retry")
    public Map<String, Object> retry(@PathVariable UUID id) {
        users.require(Permissions.MODULE_MANAGE);
        return Map.of("requeued", dispatcher.retry(id));
    }

    private ModuleView view(ModuleRegistration r) {
        Optional<HrModule> m = registry.installedModule(r.getModuleId());
        ModuleDescriptor d = m.map(HrModule::descriptor).orElse(null);
        HrModule.ModuleHealth health = m.map(mod -> {
            try { return mod.health(); } catch (RuntimeException e) { return HrModule.ModuleHealth.down("Health check failed"); }
        }).orElse(null);
        return new ModuleView(r.getModuleId(), r.getName(), r.getVersion(), r.getApiVersion(), r.getKind(), r.getStatus().name(),
                r.getDescription(), r.getFailureReason(), r.getInstalledAt(), r.getActivatedAt(),
                d == null ? List.of() : d.dependencies(), registry.activeDependents(r.getModuleId()),
                d == null ? List.of() : d.permissions(), d == null ? List.of() : d.publishedEvents(),
                d == null ? List.of() : d.consumedEvents(), health);
    }
}
