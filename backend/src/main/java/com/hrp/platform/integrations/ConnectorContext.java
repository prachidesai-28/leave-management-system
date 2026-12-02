package com.hrp.platform.integrations;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/** Runtime view of a configured connector handed to connector implementations. Secrets are decrypted only here. */
public record ConnectorContext(URI baseUrl, String credential, Map<String, Object> settings, Duration timeout, OutboundHttp http) {
}
