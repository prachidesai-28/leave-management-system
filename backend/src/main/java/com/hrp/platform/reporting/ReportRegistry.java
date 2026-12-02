package com.hrp.platform.reporting;

import com.hrp.platform.common.ApiException;
import com.hrp.platform.modules.ModuleStateService;
import com.hrp.platform.security.CurrentUser;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ReportRegistry {

    private final Map<String, ReportProvider> providers;
    private final ModuleStateService modules;

    public ReportRegistry(List<ReportProvider> providers, ModuleStateService modules) {
        this.providers = providers.stream().collect(Collectors.toMap(ReportProvider::id, Function.identity(), (a, b) -> a, TreeMap::new));
        this.modules = modules;
    }

    public List<ReportProvider> available(CurrentUser user) {
        return providers.values().stream()
                .filter(p -> modules.isActive(p.moduleId()))
                .filter(p -> p.anyPermission().stream().anyMatch(user::has))
                .toList();
    }

    public ReportResult run(CurrentUser user, String reportId, ReportParams params) {
        ReportProvider p = providers.get(reportId);
        if (p == null || !modules.isActive(p.moduleId())) throw ApiException.notFound("Report");
        if (p.anyPermission().stream().noneMatch(user::has)) throw ApiException.forbidden("You do not have access to this report");
        return p.run(user, params);
    }

    public Optional<ReportProvider> find(String id) {
        return Optional.ofNullable(providers.get(id));
    }
}
