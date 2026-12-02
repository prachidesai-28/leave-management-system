package com.hrp.platform.modules;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fast lookup of module activation state. Refreshed after every change and periodically
 * (so multiple application instances converge within 30 seconds).
 */
@Service
public class ModuleStateService {

    private final JdbcTemplate jdbc;
    private volatile Map<String, String> states = Map.of();

    public ModuleStateService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isActive(String moduleId) {
        return "ACTIVE".equals(states.get(moduleId));
    }

    public Set<String> activeModules() {
        return states.entrySet().stream().filter(e -> "ACTIVE".equals(e.getValue())).map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void refresh() {
        Map<String, String> loaded = new ConcurrentHashMap<>();
        jdbc.query("select module_id, status from module_registration", rs -> { loaded.put(rs.getString(1), rs.getString(2)); });
        states = loaded;
    }
}
