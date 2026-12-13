package com.pashaboston.app.support;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Thin helper over JdbcTemplate. All SQL in this project is written by hand
 * (no ORM) so every query the app runs is visible in the controllers.
 */
@Component
public class Db {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public Db(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
    }

    public List<Map<String, Object>> list(String sql, Object... args) {
        return jdbc.queryForList(sql, args);
    }

    /** First row, or 404 with the given name if there is none. */
    public Map<String, Object> one(String what, String sql, Object... args) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
        if (rows.isEmpty()) throw ApiException.notFound(what);
        return rows.get(0);
    }

    public boolean exists(String sql, Object... args) {
        return !jdbc.queryForList(sql, args).isEmpty();
    }

    /** INSERT and return the AUTO_INCREMENT id. */
    public long insert(String sql, Object... args) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public int update(String sql, Object... args) {
        return jdbc.update(sql, args);
    }

    /** UPDATE/DELETE that must touch a row, otherwise 404. */
    public void mustUpdate(String what, String sql, Object... args) {
        if (jdbc.update(sql, args) == 0) throw ApiException.notFound(what);
    }

    /** Run several statements as one all-or-nothing transaction. */
    public <T> T inTransaction(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }

    // ---------- small validation helpers used by the controllers ----------

    public static <T> T required(T value, String field) {
        if (value == null || (value instanceof String s && s.isBlank()))
            throw ApiException.badRequest("'" + field + "' is required");
        return value;
    }

    public static java.sql.Date date(String value, String field) {
        required(value, field);
        try {
            return java.sql.Date.valueOf(LocalDate.parse(value));
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("'" + field + "' must be a date like 2026-12-31");
        }
    }

    public static java.sql.Time time(String value, String field) {
        required(value, field);
        try {
            return java.sql.Time.valueOf(LocalTime.parse(value.length() == 5 ? value + ":00" : value));
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("'" + field + "' must be a time like 23:00");
        }
    }

    public static String oneOf(String value, String field, String... allowed) {
        required(value, field);
        String v = value.trim().toUpperCase();
        for (String a : allowed) if (a.equals(v)) return v;
        throw ApiException.badRequest("'" + field + "' must be one of " + String.join(", ", allowed));
    }

    public static int positive(Integer value, String field) {
        required(value, field);
        if (value <= 0) throw ApiException.badRequest("'" + field + "' must be greater than 0");
        return value;
    }

    public static int nonNegative(Integer value, String field) {
        required(value, field);
        if (value < 0) throw ApiException.badRequest("'" + field + "' can't be negative");
        return value;
    }
}
