package com.cloudbase.service.account;

import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.GitHubConnection;
import com.cloudbase.model.NotificationPrefs;
import com.cloudbase.model.UserAccount;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.List;

/** What the API says about a user: never the password hash, the GitHub token or the two-step secret. */
public final class AccountMapper {

    private AccountMapper() {
    }

    public static UserAccount toAccount(UserEntity user) {
        return new UserAccount(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getAccountStatus(),
                user.isDeploymentEnabled(),
                user.isEmailVerified(),
                gitHubOf(user),
                user.isOnboardingDismissed(),
                new NotificationPrefs(
                        user.isNotifyEmailDeployments(),
                        user.isNotifyEmailFailures(),
                        user.isNotifyEmailWeeklyUsage()
                ),
                user.isTotpEnabled()
        );
    }

    /** A username without a token is not a working link: nothing can be listed or deployed with it. */
    private static GitHubConnection gitHubOf(UserEntity user) {
        if (!StringUtils.hasText(user.getGithubUsername()) || !StringUtils.hasText(user.getGithubAccessToken())) {
            return GitHubConnection.disconnected();
        }
        return new GitHubConnection(
                true,
                user.getGithubUsername(),
                user.getGithubDisplayName(),
                user.getGithubAvatarUrl(),
                user.getGithubConnectedAt(),
                scopesOf(user)
        );
    }

    private static List<String> scopesOf(UserEntity user) {
        if (!StringUtils.hasText(user.getGithubScopes())) {
            return List.of();
        }
        return Arrays.stream(user.getGithubScopes().split(","))
                .map(String::trim)
                .filter(scope -> !scope.isEmpty())
                .toList();
    }
}
