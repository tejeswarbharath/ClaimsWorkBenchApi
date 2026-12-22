package com.ceci.claimsworkbenchapi.auth.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.common.exception.UnauthorizedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class CurrentUserProvider {

    public AuthenticatedUser getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new UnauthorizedException("Authentication is required");
        }
        return user;
    }
}
