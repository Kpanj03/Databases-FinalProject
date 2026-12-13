package com.pashaboston.app.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.ApiException;
import com.pashaboston.app.support.Db;

/** Staff: managers, promoters, VIP hosts, bartenders, security. */
@RestController
@RequestMapping("/api/employees")
public class EmployeeController {

    private final Db db;
    public EmployeeController(Db db) { this.db = db; }

    static final String[] ROLES = {"GENERAL_MANAGER", "EVENT_MANAGER", "PROMOTER", "VIP_HOST", "BARTENDER", "SECURITY"};

    public record EmployeeRequest(String firstName, String lastName, String email, String phone, String role,
                                  Integer venueId, Integer supervisorId, String hireDate, Double hourlyRate) {}

    private static final String SELECT = """
        SELECT e.employee_id, e.first_name, e.last_name, e.email, e.phone, e.role,
               e.venue_id, v.name AS venue_name, e.supervisor_id,
               CONCAT(s.first_name, ' ', s.last_name) AS supervisor_name,
               DATE_FORMAT(e.hire_date, '%Y-%m-%d') AS hire_date, e.hourly_rate
        FROM employee e
        JOIN venue v ON v.venue_id = e.venue_id
        LEFT JOIN employee s ON s.employee_id = e.supervisor_id
        """;

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "venueId", required = false) Integer venueId,
                                          @RequestParam(value = "role", required = false) String role) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (venueId != null) { sql.append(" AND e.venue_id = ?"); args.add(venueId); }
        if (role != null && !role.isBlank()) { sql.append(" AND e.role = ?"); args.add(role.toUpperCase()); }
        sql.append(" ORDER BY e.venue_id, FIELD(e.role,'GENERAL_MANAGER','EVENT_MANAGER','PROMOTER','VIP_HOST','BARTENDER','SECURITY'), e.last_name");
        return db.list(sql.toString(), args.toArray());
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable("id") int id) {
        return db.one("Employee " + id, SELECT + " WHERE e.employee_id = ?", id);
    }

    /** Showcase query Q9: everyone who reports to this employee, directly or indirectly (recursive CTE). */
    @GetMapping("/{id}/team")
    public List<Map<String, Object>> team(@PathVariable("id") int id) {
        get(id);
        return db.list("""
            WITH RECURSIVE team AS (
                SELECT employee_id, first_name, last_name, role, supervisor_id, 0 AS level
                FROM employee WHERE employee_id = ?
                UNION ALL
                SELECT e.employee_id, e.first_name, e.last_name, e.role, e.supervisor_id, t.level + 1
                FROM employee e JOIN team t ON e.supervisor_id = t.employee_id
            )
            SELECT * FROM team ORDER BY level, role, last_name""", id);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody EmployeeRequest r) {
        long id = db.insert("""
            INSERT INTO employee (first_name, last_name, email, phone, role, venue_id, supervisor_id, hire_date, hourly_rate)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", values(r, null));
        return ResponseEntity.status(HttpStatus.CREATED).body(get((int) id));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable("id") int id, @RequestBody EmployeeRequest r) {
        Object[] v = values(r, id);
        db.mustUpdate("Employee " + id, """
            UPDATE employee SET first_name = ?, last_name = ?, email = ?, phone = ?, role = ?, venue_id = ?,
                                supervisor_id = ?, hire_date = ?, hourly_rate = ?
            WHERE employee_id = ?""", v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], id);
        return get(id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") int id) {
        db.mustUpdate("Employee " + id, "DELETE FROM employee WHERE employee_id = ?", id);
        return ResponseEntity.noContent().build();
    }

    private Object[] values(EmployeeRequest r, Integer selfId) {
        if (r.supervisorId() != null && r.supervisorId().equals(selfId))
            throw ApiException.badRequest("An employee can't supervise themselves");
        if (r.supervisorId() != null)
            db.one("Supervisor " + r.supervisorId(), "SELECT 1 FROM employee WHERE employee_id = ?", r.supervisorId());
        Double rate = Db.required(r.hourlyRate(), "hourlyRate");
        if (rate < 0) throw ApiException.badRequest("'hourlyRate' can't be negative");
        return new Object[] {
            Db.required(r.firstName(), "firstName").trim(), Db.required(r.lastName(), "lastName").trim(),
            Db.required(r.email(), "email").trim(), Db.required(r.phone(), "phone").trim(),
            Db.oneOf(r.role(), "role", ROLES), Db.required(r.venueId(), "venueId"), r.supervisorId(),
            Db.date(r.hireDate(), "hireDate"), rate
        };
    }
}
