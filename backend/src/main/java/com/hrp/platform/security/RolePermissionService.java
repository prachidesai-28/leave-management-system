package com.hrp.platform.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Resolves role -> permission grants (cached; invalidated when grants change). */
@Service
public class RolePermissionService {

    private final JdbcTemplate jdbc;
    private volatile Map<String, Set<String>> cache;

    public RolePermissionService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Set<String> permissionsFor(Collection<String> roles) {
        Map<String, Set<String>> grants = grants();
        Set<String> result = new TreeSet<>();
        for (String role : roles) result.addAll(grants.getOrDefault(role, Set.of()));
        return Collections.unmodifiableSet(result);
    }

    public Map<String, Set<String>> grants() {
        Map<String, Set<String>> local = cache;
        if (local == null) {
            Map<String, Set<String>> loaded = new ConcurrentHashMap<>();
            // Only grants for permissions that a module has registered are effective.
            jdbc.query("select rp.role_code, rp.permission_code from role_permission rp join permission p on p.code = rp.permission_code",
                    rs -> { loaded.computeIfAbsent(rs.getString(1), k -> new TreeSet<>()).add(rs.getString(2)); });
            cache = local = loaded;
        }
        return local;
    }

    public List<String> roles() {
        return jdbc.queryForList("select code from role order by code", String.class);
    }

    public void invalidate() {
        cache = null;
    }
}
