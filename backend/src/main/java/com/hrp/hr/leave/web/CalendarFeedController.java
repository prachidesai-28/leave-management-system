package com.hrp.hr.leave.web;

import com.hrp.hr.leave.service.CalendarFeedService;
import com.hrp.platform.security.CurrentUserProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

/**
 * Calendar subscription. The feed endpoint is public (calendar apps cannot log in): the secret token in the link
 * is the credential. Managing the link needs a normal login.
 */
@RestController
@RequestMapping("/api/v1/leave/ical")
public class CalendarFeedController {

    private final CalendarFeedService service;
    private final CurrentUserProvider users;

    public CalendarFeedController(CalendarFeedService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    @GetMapping
    public CalendarFeedService.FeedStatus status() {
        return service.status(users.get());
    }

    @PostMapping
    public CalendarFeedService.NewFeed create() {
        return service.rotate(users.get());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke() {
        service.revoke(users.get());
    }

    @GetMapping("/feed/{token:[A-Za-z0-9_-]{20,100}}.ics")
    public ResponseEntity<String> feed(@PathVariable String token) {
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "calendar", java.nio.charset.StandardCharsets.UTF_8))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(15)).cachePrivate())
                .header("Content-Disposition", "inline; filename=\"leave.ics\"")
                .body(service.feed(token));
    }
}
