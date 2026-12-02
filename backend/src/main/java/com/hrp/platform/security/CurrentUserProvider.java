package com.hrp.platform.security;

import com.hrp.platform.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class CurrentUserProvider {

    public CurrentUser get() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof HrpAuthentication hrp) return hrp.getPrincipal();
        throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required");
    }

    /** Throws 403 unless the current user holds the permission. */
    public CurrentUser require(String permission) {
        CurrentUser user = get();
        if (!user.has(permission)) throw ApiException.forbidden("You do not have permission to perform this action");
        return user;
    }

    public static void require(CurrentUser user, String permission) {
        if (!user.has(permission)) throw ApiException.forbidden("You do not have permission to perform this action");
    }
}
