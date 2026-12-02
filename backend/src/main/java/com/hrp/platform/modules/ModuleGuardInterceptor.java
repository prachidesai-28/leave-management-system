package com.hrp.platform.modules;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrp.platform.common.GlobalExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Rejects requests to API routes owned by an inactive module. */
@Configuration
public class ModuleGuardInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    private final List<HrModule> modules;
    private final ModuleStateService state;
    private final ObjectMapper mapper;
    private volatile List<Map.Entry<String, String>> prefixToModule;

    public ModuleGuardInterceptor(@Lazy List<HrModule> modules, ModuleStateService state, ObjectMapper mapper) {
        this.modules = modules;
        this.state = state;
        this.mapper = mapper;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String path = request.getRequestURI();
        for (Map.Entry<String, String> entry : prefixes()) {
            if (path.startsWith(entry.getKey())) {
                if (state.isActive(entry.getValue())) return true;
                response.setStatus(HttpStatus.NOT_FOUND.value());
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                mapper.writeValue(response.getOutputStream(), GlobalExceptionHandler.body(HttpStatus.NOT_FOUND,
                        "MODULE_DISABLED", "This feature belongs to a module that is not active"));
                return false;
            }
        }
        return true;
    }

    private List<Map.Entry<String, String>> prefixes() {
        List<Map.Entry<String, String>> local = prefixToModule;
        if (local == null) {
            // Longest prefix first so nested prefixes resolve to the most specific module.
            local = modules.stream()
                    .flatMap(m -> m.descriptor().apiPrefixes().stream().map(p -> Map.entry(p, m.descriptor().id())))
                    .sorted(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed())
                    .toList();
            prefixToModule = local;
        }
        return local;
    }
}
