package com.productivity.app.service;

import com.productivity.core.security.Workspace;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class Accounts {
    private final JdbcTemplate jdbc;
    private final DataSource database;
    private final SecureRandom random = new SecureRandom();

    public Accounts(JdbcTemplate jdbc, DataSource database) {
        this.jdbc = jdbc;
        this.database = database;
    }

    public UUID create(String name, String email, String password) {
        UUID id = UUID.randomUUID();
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        var encoder = Base64.getEncoder();
        jdbc.update("insert into focus_accounts(id,email,full_name,salt,password_hash) values (?,?,?,?,?)",
                id, email, name, encoder.encodeToString(salt), encoder.encodeToString(hash(password, salt)));
        return id;
    }

    public UUID authenticate(String email, String password) {
        var rows = jdbc.query("select id,salt,password_hash from focus_accounts where email=?",
                (rs, row) -> new Credential(rs.getObject(1, UUID.class), Base64.getDecoder().decode(rs.getString(2)),
                        Base64.getDecoder().decode(rs.getString(3))), email);
        var credential = rows.isEmpty() ? new Credential(null, new byte[16], new byte[32]) : rows.get(0);
        return MessageDigest.isEqual(hash(password, credential.salt()), credential.hash()) ? credential.id() : null;
    }

    public void prepare(UUID id) {
        String schema = Workspace.schema(id);
        Flyway.configure().dataSource(database).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration", "classpath:db/vendor/{vendor}").load().migrate();
    }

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
