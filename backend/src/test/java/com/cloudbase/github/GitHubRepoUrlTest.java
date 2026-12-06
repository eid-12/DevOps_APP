package com.cloudbase.github;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Owner and repository go into GitHub API paths called with the user's token: only real GitHub names pass. */
class GitHubRepoUrlTest {

    private static String parse(String url) {
        GitHubRepoClient.OwnerRepo or = GitHubRepoClient.parseOwnerRepo(url);
        return or.owner() + "/" + or.repo();
    }

    @Test
    void theWaysPeopleWriteARepositoryAllWork() {
        assertEquals("eid-12/DevOps_APP", parse("https://github.com/eid-12/DevOps_APP"));
        assertEquals("eid-12/DevOps_APP", parse("https://github.com/eid-12/DevOps_APP.git"));
        assertEquals("eid-12/DevOps_APP", parse("https://github.com/eid-12/DevOps_APP/"));
        assertEquals("eid-12/DevOps_APP", parse("git@github.com:eid-12/DevOps_APP.git"));
        assertEquals("eid-12/DevOps_APP", parse("github.com/eid-12/DevOps_APP"));
        assertEquals("eid-12/DevOps_APP", parse("https://www.github.com/eid-12/DevOps_APP/tree/main/backend"));
        assertEquals("org/my.site", parse("https://GitHub.com/org/my.site?tab=readme-ov-file#top"));
        assertEquals("eid-12/DevOps_APP", parse("eid-12/DevOps_APP")); // the short form people type
    }

    @Test
    void everyFormIsStoredTheSameWaySoWebhooksStillMatch() {
        for (String typed : List.of("eid-12/DevOps_APP", "git@github.com:eid-12/DevOps_APP.git", "https://www.github.com/eid-12/DevOps_APP/tree/main",
                "https://github.com/eid-12/DevOps_APP/")) {
            assertEquals("https://github.com/eid-12/DevOps_APP", GitHubRepoClient.canonicalUrl(typed), typed);
        }
    }

    @Test
    void anythingElseIsRefused() {
        for (String bad : List.of(
                "https://evil.com/?x=github.com/owner/repo",
                "https://notgithub.com/owner/repo",
                "https://github.com.evil.com/owner/repo",
                "https://github.com/../user",
                "https://github.com/owner/..",
                "https://github.com/owner/.",
                "https://github.com/%2e%2e/user",
                "https://github.com/owner/re%2fpo",
                "https://github.com/-owner/repo",
                "https://github.com/owner",
                "https://github.com/own er/repo",
                "https://gitlab.com/owner/repo",
                "evil.com/owner/repo",
                "https://evil.com/owner/repo",
                "")) {
            assertThrows(GitHubOAuthException.class, () -> GitHubRepoClient.parseOwnerRepo(bad), bad);
        }
    }
}
