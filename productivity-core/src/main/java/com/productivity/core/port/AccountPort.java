package com.productivity.core.port;

import java.util.UUID;

/**
 * Port for workspace account lookup, verification, and provisioning without coupling
 * feature modules to {@code productivity-app}.
 */
public interface AccountPort {
    boolean exists(UUID id);

    void ensurePrepared(UUID id);

    void prepare(UUID id);

    String fullName(UUID id);

    AccountRecord findRecord(UUID id);

    UUID findIdByEmail(String email);

    UUID authenticate(String email, String password);

    boolean verifyPassword(String password, String saltBase64, String hashBase64);

    UUID create(String name, String email, String password);

    UUID restoreAccount(UUID preferredId, String name, String email, String saltBase64, String passwordHashBase64);

    void delete(UUID id);

    record AccountRecord(UUID id, String email, String fullName, String salt, String passwordHash) {}
}
