package com.cloudbase.service.account;

import com.cloudbase.dto.AuthDtos.NotificationPrefsRequest;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.UserAccount;
import com.cloudbase.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** What a user may see and change about their own account. The email address stays fixed. */
@Service
@Transactional
public class ProfileService {

    private static final int MAX_NAME = 120;

    private final UserDirectory directory;
    private final UserRepository users;

    ProfileService(UserDirectory directory, UserRepository users) {
        this.directory = directory;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public UserAccount get(UserEntity caller) {
        return AccountMapper.toAccount(directory.current(caller));
    }

    public UserAccount rename(UserEntity caller, String name) {
        String wanted = name == null ? "" : name.trim();
        if (wanted.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name is required");
        }
        if (wanted.length() > MAX_NAME) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name is too long");
        }
        UserEntity user = directory.current(caller);
        user.setName(wanted);
        return AccountMapper.toAccount(users.save(user));
    }

    public UserAccount dismissOnboarding(UserEntity caller) {
        UserEntity user = directory.current(caller);
        user.setOnboardingDismissed(true);
        return AccountMapper.toAccount(users.save(user));
    }

    public UserAccount updateNotifications(UserEntity caller, NotificationPrefsRequest prefs) {
        UserEntity user = directory.current(caller);
        user.setNotifyEmailDeployments(prefs.emailDeployments());
        user.setNotifyEmailFailures(prefs.emailFailures());
        user.setNotifyEmailWeeklyUsage(prefs.emailWeeklyUsage());
        return AccountMapper.toAccount(users.save(user));
    }
}
