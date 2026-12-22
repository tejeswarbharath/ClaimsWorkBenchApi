package com.ceci.claimsworkbenchapi.auth.mapper;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.dto.UserProfileDto;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import org.springframework.stereotype.Component;

@Component
public class AuthMapper {

    public UserProfileDto toUserProfile(UserAccount account) {
        return new UserProfileDto(
                account.getId(),
                account.getName(),
                account.getEmail(),
                account.getRole(),
                account.getRole().getDisplayName(),
                account.getAvatarUrl()
        );
    }

    public AuthenticatedUser toAuthenticatedUser(UserAccount account) {
        return new AuthenticatedUser(
                account.getId(),
                account.getName(),
                account.getEmail(),
                account.getRole(),
                account.getAvatarUrl()
        );
    }
}
