package com.hrp.platform.ai.tools;

import com.hrp.platform.ai.AiConfiguration;
import com.hrp.platform.modules.ModuleStateService;
import com.hrp.platform.security.CurrentUser;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Allowlist of tools. A user is offered only tools their permissions, active modules and enabled features allow. */
@Service
public class AiToolRegistry {

    private final Map<String, AiTool> tools;
    private final ModuleStateService modules;

    public AiToolRegistry(List<AiTool> tools, ModuleStateService modules) {
        this.tools = tools.stream().collect(Collectors.toMap(AiTool::name, Function.identity(),
                (a, b) -> { throw new IllegalStateException("Duplicate AI tool " + a.name()); }, TreeMap::new));
        for (String name : this.tools.keySet()) {
            if (!name.matches("^[a-z][a-z0-9_]{2,63}$")) throw new IllegalStateException("Invalid tool name " + name);
        }
        this.modules = modules;
    }

    public List<AiTool> availableFor(CurrentUser user, AiConfiguration config) {
        return tools.values().stream()
                .filter(t -> modules.isActive(t.moduleId()))
                .filter(t -> config.featureEnabled(t.feature()))
                .filter(t -> t.anyPermission().stream().anyMatch(user::has))
                .toList();
    }

    /** Looks up a tool only if it is in the set offered to this user (the model cannot reach any other tool). */
    public Optional<AiTool> resolve(String name, List<AiTool> offered) {
        return offered.stream().filter(t -> t.name().equals(name)).findFirst();
    }

    public Collection<AiTool> all() {
        return tools.values();
    }
}
