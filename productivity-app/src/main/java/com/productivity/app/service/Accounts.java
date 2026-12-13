package com.productivity.app.service;

import com.productivity.core.port.AccountPort;
import com.productivity.core.security.Workspace;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class Accounts implements AccountPort, SmartInitializingSingleton {
    private final JdbcTemplate jdbc;
    private final DataSource database;
    private final SecureRandom random = new SecureRandom();
    private final Set<UUID> prepared = ConcurrentHashMap.newKeySet();

    public Accounts(JdbcTemplate jdbc, DataSource database) {
        this.jdbc = jdbc;
        this.database = database;
    }

    @Override
    public void afterSingletonsInstantiated() {
        migrateExistingWorkspaces();
    }

    public void migrateExistingWorkspaces() {
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            List<UUID> accountIds = jdbc.query("select id from focus_accounts order by id",
                    (rs, row) -> rs.getObject(1, UUID.class));
            for (UUID id : accountIds) {
                ensurePrepared(id);
            }
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    public UUID create(String name, String email, String password) {
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            UUID id = UUID.randomUUID();
            byte[] salt = new byte[16];
            random.nextBytes(salt);
            var encoder = Base64.getEncoder();
            jdbc.update("insert into focus_accounts(id,email,full_name,salt,password_hash) values (?,?,?,?,?)",
                    id, email, name, encoder.encodeToString(salt), encoder.encodeToString(hash(password, salt)));
            return id;
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    public UUID authenticate(String email, String password) {
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            var rows = jdbc.query("select id,salt,password_hash from focus_accounts where email=?",
                    (rs, row) -> new Credential(rs.getObject(1, UUID.class), Base64.getDecoder().decode(rs.getString(2)),
                            Base64.getDecoder().decode(rs.getString(3))), email);
            var credential = rows.isEmpty() ? new Credential(null, new byte[16], new byte[32]) : rows.get(0);
            return MessageDigest.isEqual(hash(password, credential.salt()), credential.hash()) ? credential.id() : null;
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    public void prepare(UUID id) {
        String schema = Workspace.schema(id);
        boolean postgres = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection ->
                "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())));
        var migration = Flyway.configure()
                .dataSource(database)
                .schemas(schema)
                .defaultSchema(schema)
                .ignoreMigrationPatterns("*:missing")
                .outOfOrder(true);
        if (postgres) {
            migration.locations("classpath:db/migration", "classpath:db/account/postgresql");
        } else {
            migration.locations("classpath:db/migration");
        }
        migration.load().migrate();
        prepared.add(id);
    }

    public void ensurePrepared(UUID id) {
        if (id == null || prepared.contains(id)) return;
        synchronized (this) {
            if (prepared.contains(id)) return;
            prepare(id);
        }
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String fullName(UUID id) {
        if (id == null) return null;
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            var rows = jdbc.query("select full_name from focus_accounts where id=?",
                    (rs, row) -> rs.getString(1), id);
            if (rows.isEmpty()) return null;
            String name = rows.get(0);
            return name == null || name.isBlank() ? null : name.strip();
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    public boolean exists(UUID id) {
        if (id == null) return false;
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            Integer count = jdbc.queryForObject("select count(*) from focus_accounts where id=?", Integer.class, id);
            return count != null && count > 0;
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public AccountRecord findRecord(UUID id) {
        if (id == null) return null;
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            var rows = jdbc.query("select id,email,full_name,salt,password_hash from focus_accounts where id=?",
                    (rs, row) -> new AccountRecord(rs.getObject(1, UUID.class), rs.getString(2),
                            rs.getString(3), rs.getString(4), rs.getString(5)), id);
            return rows.isEmpty() ? null : rows.get(0);
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public UUID findIdByEmail(String email) {
        if (email == null || email.isBlank()) return null;
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            var rows = jdbc.query("select id from focus_accounts where email=?",
                    (rs, row) -> rs.getObject(1, UUID.class), email);
            return rows.isEmpty() ? null : rows.get(0);
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    public boolean verifyPassword(String password, String saltBase64, String hashBase64) {
        if (password == null || saltBase64 == null || hashBase64 == null) return false;
        try {
            byte[] salt = Base64.getDecoder().decode(saltBase64);
            byte[] expected = Base64.getDecoder().decode(hashBase64);
            return MessageDigest.isEqual(hash(password, salt), expected);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public UUID restoreAccount(UUID preferredId, String name, String email, String saltBase64, String passwordHashBase64) {
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            if (findIdByEmail(email) != null) {
                throw new DuplicateKeyException("An account with this email already exists.");
            }
            UUID id = preferredId != null && !exists(preferredId) ? preferredId : UUID.randomUUID();
            jdbc.update("insert into focus_accounts(id,email,full_name,salt,password_hash) values (?,?,?,?,?)",
                    id, email, name, saltBase64, passwordHashBase64);
            return id;
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void delete(UUID id) {
        if (id == null) return;
        UUID previous = Workspace.current();
        if (previous != null) Workspace.leave();
        try {
            String schema = Workspace.schema(id);
            if (schema.matches("ws_[0-9a-f]{32}")) {
                jdbc.execute("drop schema if exists " + schema + " cascade");
            }
            jdbc.update("delete from focus_accounts where id=?", id);
            prepared.remove(id);
        } finally {
            if (previous != null) Workspace.enter(previous);
        }
    }

    private record Credential(UUID id, byte[] salt, byte[] hash) {}

    private static byte[] hash(String password, byte[] salt) {
        var spec = new PBEKeySpec(password.toCharArray(), salt, 600000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        } finally {
            spec.clearPassword();
        }
    }
}
