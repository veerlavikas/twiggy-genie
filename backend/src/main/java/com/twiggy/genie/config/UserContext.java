package com.twiggy.genie.config;

import com.twiggy.genie.model.UserEntity;

public class UserContext {
    private static final ThreadLocal<UserEntity> CURRENT = new ThreadLocal<>();

    public static void set(UserEntity user) { CURRENT.set(user); }
    public static UserEntity get() { return CURRENT.get(); }
    public static void clear() { CURRENT.remove(); }
}
