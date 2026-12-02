package com.hrp.platform.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.hrp.platform.ai.tools.AiTool;
import com.hrp.platform.ai.tools.ToolContext;
import com.hrp.platform.ai.tools.ToolInputs;
import com.hrp.platform.ai.tools.ToolOutput;
import com.hrp.platform.modules.HrModule;
import com.hrp.platform.modules.ModuleDescriptor;
import com.hrp.platform.modules.ModuleStateService;
import com.hrp.platform.modules.PlatformModules;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.Permissions;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;

/**
 * Natural-language navigation. Destinations are the navigation entries registered by active modules
 * that the user may see; the tool returns a route, it never bypasses the page's own authorization.
 */
@Component
public class NavigationTool implements AiTool, AiIntentProvider {

    private final List<HrModule> modules;
    private final ModuleStateService state;

    public NavigationTool(@Lazy List<HrModule> modules, ModuleStateService state) {
        this.modules = modules;
        this.state = state;
    }

    @Override public String name() { return "open_page"; }

    @Override public String description() {
        return "Open a page of the Leave Management System for the user. Destinations: dashboard, my-leave, calendar, policies, approvals, staffing, reports, "
                + "exceptions, balances, leave-config, employees, ai, audit, users, modules, integrations, ai-admin. Only pages the user may access are allowed.";
    }

    @Override public Map<String, Object> inputSchema() {
        return ToolInputs.schema(Map.of("destination", ToolInputs.string("Destination id, e.g. approvals or calendar"),
                "scope", ToolInputs.enumProp("Optional calendar scope", List.of("SELF", "TEAM", "ORG"))), "destination");
    }

    @Override public String moduleId() { return PlatformModules.AI; }

    @Override public AiFeature feature() { return AiFeature.NAVIGATION; }

    @Override public List<String> anyPermission() { return List.of(Permissions.AI_ASSISTANT_USE); }

    private List<ModuleDescriptor.NavigationEntry> allowed(CurrentUser user) {
        List<ModuleDescriptor.NavigationEntry> out = new ArrayList<>();
        for (HrModule m : modules) {
            if (!state.isActive(m.descriptor().id())) continue;
            for (ModuleDescriptor.NavigationEntry n : m.descriptor().navigation()) {
                if (n.anyPermission().isEmpty() || n.anyPermission().stream().anyMatch(user::has)) out.add(n);
            }
        }
        return out;
    }

    @Override
    public ToolOutput execute(ToolContext ctx, JsonNode input) {
        ToolInputs.onlyKeys(input, Set.of("destination", "scope"));
        String dest = ToolInputs.requiredStr(input, "destination", 40).toLowerCase(Locale.ROOT);
        Optional<String> scope = ToolInputs.oneOf(input, "scope", List.of("SELF", "TEAM", "ORG"));
        Optional<ModuleDescriptor.NavigationEntry> entry = allowed(ctx.user()).stream().filter(n -> n.id().equals(dest)).findFirst();
        if (entry.isEmpty()) {
            return ToolOutput.of("That page isn't available to you.", Map.of("opened", false, "reason", "not available to this user"), null, List.of());
        }
        String path = entry.get().path() + (dest.equals("calendar") && scope.isPresent() ? "?scope=" + scope.get() : "");
        ToolOutput.Link link = new ToolOutput.Link("Open " + entry.get().label(), path);
        return new ToolOutput("Opening " + entry.get().label() + ".", Map.of("opened", true, "page", entry.get().label()), null, List.of(), null, link);
    }

    private static final Map<String, List<String>> KEYWORDS = new LinkedHashMap<>();
    static {
        KEYWORDS.put("approvals", List.of("pending approvals", "approval", "approve"));
        KEYWORDS.put("calendar", List.of("calendar"));
        KEYWORDS.put("my-leave", List.of("my leave", "my requests"));
        KEYWORDS.put("reports", List.of("report"));
        KEYWORDS.put("staffing", List.of("staffing"));
        KEYWORDS.put("exceptions", List.of("exception"));
        KEYWORDS.put("employees", List.of("employee management", "employees"));
        KEYWORDS.put("policies", List.of("policies", "policy page"));
        KEYWORDS.put("leave-config", List.of("leave setup", "leave settings"));
        KEYWORDS.put("balances", List.of("balances page", "balance adjustments"));
        KEYWORDS.put("dashboard", List.of("dashboard", "home"));
        KEYWORDS.put("audit", List.of("audit"));
        KEYWORDS.put("modules", List.of("modules"));
        KEYWORDS.put("integrations", List.of("integrations"));
        KEYWORDS.put("ai-admin", List.of("ai settings"));
    }

    @Override
    public List<Plan> match(String m, LocalDate today) {
        if (!(m.startsWith("open ") || m.startsWith("go to ") || m.startsWith("show me the ") || m.startsWith("take me to ") || m.startsWith("navigate"))) return List.of();
        for (Map.Entry<String, List<String>> e : KEYWORDS.entrySet()) {
            if (e.getValue().stream().anyMatch(m::contains)) {
                Map<String, Object> in = new HashMap<>(Map.of("destination", e.getKey()));
                if (e.getKey().equals("calendar")) {
                    if (m.contains("team")) in.put("scope", "TEAM");
                    else if (m.contains("organization") || m.contains("company")) in.put("scope", "ORG");
                }
                return List.of(new Plan(90, List.of(new PlannedCall(name(), in))));
            }
        }
        return List.of();
    }
}
