package com.hrp.platform.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Provider presets. Endpoints are fixed in code (not admin-editable) so a stored configuration
 * cannot redirect requests; only OPENAI_COMPATIBLE takes a base URL, which must pass the allowlist.
 */
@Configuration
public class ProviderConfiguration {

    public record Preset(String id, String label, String defaultModel, boolean needsBaseUrl, String keyHint) {}

    public static final List<Preset> PRESETS = List.of(
            new Preset("GEMINI", "Google Gemini", "gemini-flash-latest", false, "Google AI Studio API key"),
            new Preset("ANTHROPIC", "Anthropic Claude", "claude-opus-5-5", false, "Anthropic Console API key"),
            new Preset("GROQ", "Groq", "llama-3.3-70b-versatile", false, "Groq Console API key"),
            new Preset("OPENAI", "OpenAI", "gpt-4.1-mini", false, "OpenAI API key"),
            new Preset("OPENAI_COMPATIBLE", "Other OpenAI-compatible endpoint", "", true, "API key for the endpoint"));

    @Bean
    public AiProvider groqProvider(ObjectMapper mapper) {
        return new OpenAiCompatibleProvider("GROQ", "https://api.groq.com/openai/v1", mapper);
    }

    @Bean
    public AiProvider openAiProvider(ObjectMapper mapper) {
        return new OpenAiCompatibleProvider("OPENAI", "https://api.openai.com/v1", mapper);
    }

    @Bean
    public AiProvider openAiCompatibleProvider(ObjectMapper mapper) {
        return new OpenAiCompatibleProvider("OPENAI_COMPATIBLE", null, mapper);
    }
}
