package com.cloudbase.service.account;

import com.cloudbase.dto.AuthDtos.GitHubProfileResponse;
import com.cloudbase.dto.AuthDtos.GitHubRepoResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.github.GitHubOAuthClient;
import com.cloudbase.model.UserAccount;
import com.cloudbase.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

/**
 * The GitHub account linked to a CloudBase account. Its token stays on the server. GitHub is never called inside a
 * transaction: it may take seconds, and a database connection must not wait for it.
 */
@Service
public class GitHubAccountService {

    private final UserDirectory directory;
    private final UserRepository users;
    private final GitHubOAuthClient github;
    private final TransactionTemplate tx;

    GitHubAccountService(UserDirectory directory, UserRepository users, GitHubOAuthClient github, TransactionTemplate tx) {
        this.directory = directory;
        this.users = users;
        this.github = github;
        this.tx = tx;
    }

    /** Trades the code GitHub gave the browser for a token, and links that GitHub account to the caller. */
    public GitHubProfileResponse connect(UserEntity caller, String code) {
        GitHubOAuthClient.AccessToken token = github.exchangeCode(code.trim());
        GitHubOAuthClient.GitHubUser profile = github.fetchUser(token.value());

        tx.executeWithoutResult(status -> {
            UserEntity user = directory.current(caller);
            user.setGithubUsername(profile.login());
            user.setGithubDisplayName(profile.name());
            user.setGithubAvatarUrl(profile.avatarUrl());
            user.setGithubConnectedAt(Instant.now());
            user.setGithubScopes(String.join(",", token.scopes()));
            user.setGithubAccessToken(token.value());
            users.save(user);
        });
        return new GitHubProfileResponse(profile.login(), profile.name(), profile.avatarUrl(), token.scopes());
    }

    @Transactional
    public UserAccount disconnect(UserEntity caller) {
        UserEntity user = directory.current(caller);
        user.setGithubUsername(null);
        user.setGithubDisplayName(null);
        user.setGithubAvatarUrl(null);
        user.setGithubConnectedAt(null);
        user.setGithubScopes(null);
        user.setGithubAccessToken(null);
        return AccountMapper.toAccount(users.save(user));
    }

    public List<GitHubRepoResponse> repositories(UserEntity caller) {
        String token = directory.current(caller).getGithubAccessToken();
        if (!StringUtils.hasText(token)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "GitHub is not connected with a valid token. Connect GitHub from Account first.");
        }
        return github.listRepos(token).stream()
                .map(repo -> new GitHubRepoResponse(repo.fullName(), repo.name(), repo.htmlUrl(), repo.isPrivate(),
                        repo.defaultBranch()))
                .toList();
    }
}
