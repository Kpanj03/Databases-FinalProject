package com.pashaboston.app.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.Db;

/** Stock levels: one row per (venue, product). */
@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final Db db;
    public InventoryController(Db db) { this.db = db; }

    public record StockItem(Integer venueId, Integer productId, Integer qtyOnHand, Integer parLevel) {}
    public record CountUpdate(Integer qtyOnHand, Integer parLevel) {}
    public record Delivery(Integer quantity) {}

    private static final String SELECT = """
        SELECT i.venue_id, v.name AS venue_name, i.product_id, p.name AS product, p.category,
               i.qty_on_hand, i.par_level,
               GREATEST(i.par_level - i.qty_on_hand, 0) AS reorder_qty,
               (i.qty_on_hand < i.par_level) AS below_par,
               i.qty_on_hand * p.unit_cost AS stock_value,
               DATE_FORMAT(i.last_counted, '%Y-%m-%d') AS last_counted,
               s.name AS supplier_name
        FROM inventory i
        JOIN venue v    ON v.venue_id = i.venue_id
        JOIN product p  ON p.product_id = i.product_id
        JOIN supplier s ON s.supplier_id = p.supplier_id
        """;

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "venueId", required = false) Integer venueId,
                                          @RequestParam(value = "belowPar", required = false) Boolean belowPar,
                                          @RequestParam(value = "category", required = false) String category) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (venueId != null) { sql.append(" AND i.venue_id = ?"); args.add(venueId); }
        if (Boolean.TRUE.equals(belowPar)) sql.append(" AND i.qty_on_hand < i.par_level");
        if (category != null && !category.isBlank()) {
            sql.append(" AND p.category = ?");
            args.add(Db.oneOf(category, "category", ProductController.CATEGORIES));
        }
        sql.append(" ORDER BY v.name, p.category, p.name");
        return db.list(sql.toString(), args.toArray());
    }

    /** Showcase query Q3: everything below par, with reorder quantity, cost and who to call. */
    @GetMapping("/low-stock")
    public List<Map<String, Object>> lowStock(@RequestParam(value = "venueId", required = false) Integer venueId) {
        String sql = """
            SELECT v.name AS venue, i.venue_id, p.product_id, p.name AS product, i.qty_on_hand, i.par_level,
                   (i.par_level - i.qty_on_hand) AS reorder_qty,
                   (i.par_level - i.qty_on_hand) * p.unit_cost AS reorder_cost,
                   s.name AS supplier, s.phone AS supplier_phone
            FROM inventory i
            JOIN venue v    ON v.venue_id = i.venue_id
            JOIN product p  ON p.product_id = i.product_id
            JOIN supplier s ON s.supplier_id = p.supplier_id
            WHERE i.qty_on_hand < i.par_level""";
        if (venueId != null)
            return db.list(sql + " AND i.venue_id = ? ORDER BY reorder_cost DESC", venueId);
        return db.list(sql + " ORDER BY v.name, reorder_cost DESC");
    }

    @GetMapping("/{venueId}/{productId}")
    public Map<String, Object> get(@PathVariable("venueId") int venueId, @PathVariable("productId") int productId) {
        return db.one("Inventory item", SELECT + " WHERE i.venue_id = ? AND i.product_id = ?", venueId, productId);
    }

    /** Start stocking a product at a venue. */
    @PostMapping
    public ResponseEntity<Map<String, Object>> add(@RequestBody StockItem r) {
        int venueId = Db.required(r.venueId(), "venueId");
        int productId = Db.required(r.productId(), "productId");
        db.update("""
            INSERT INTO inventory (venue_id, product_id, qty_on_hand, par_level, last_counted)
            VALUES (?, ?, ?, ?, CURDATE())""",
            venueId, productId, Db.nonNegative(r.qtyOnHand(), "qtyOnHand"), Db.nonNegative(r.parLevel(), "parLevel"));
        return ResponseEntity.status(HttpStatus.CREATED).body(get(venueId, productId));
    }

    /** Record a physical count (and optionally change the par level). */
    @PutMapping("/{venueId}/{productId}")
    public Map<String, Object> count(@PathVariable("venueId") int venueId, @PathVariable("productId") int productId,
                                     @RequestBody CountUpdate r) {
        int qty = Db.nonNegative(r.qtyOnHand(), "qtyOnHand");
        if (r.parLevel() == null) {
            db.mustUpdate("Inventory item", """
                UPDATE inventory SET qty_on_hand = ?, last_counted = CURDATE()
                WHERE venue_id = ? AND product_id = ?""", qty, venueId, productId);
        } else {
            db.mustUpdate("Inventory item", """
                UPDATE inventory SET qty_on_hand = ?, par_level = ?, last_counted = CURDATE()
                WHERE venue_id = ? AND product_id = ?""", qty, Db.nonNegative(r.parLevel(), "parLevel"), venueId, productId);
        }
        return get(venueId, productId);
    }

    /** A delivery arrived: add bottles to what's on hand. */
    @PostMapping("/{venueId}/{productId}/receive")
    public Map<String, Object> receive(@PathVariable("venueId") int venueId, @PathVariable("productId") int productId,
                                       @RequestBody Delivery r) {
        db.mustUpdate("Inventory item", """
            UPDATE inventory SET qty_on_hand = qty_on_hand + ? WHERE venue_id = ? AND product_id = ?""",
            Db.positive(r.quantity(), "quantity"), venueId, productId);
        return get(venueId, productId);
    }

    /** Restock every below-par item at a venue up to par in one transaction (e.g. after a delivery). */
    @PostMapping("/{venueId}/restock-to-par")
    public Map<String, Object> restockToPar(@PathVariable("venueId") int venueId) {
        db.one("Venue " + venueId, "SELECT 1 FROM venue WHERE venue_id = ?", venueId);
        int rows = db.inTransaction(() -> db.update("""
            UPDATE inventory SET qty_on_hand = par_level, last_counted = CURDATE()
            WHERE venue_id = ? AND qty_on_hand < par_level""", venueId));
        return Map.of("venueId", venueId, "itemsRestocked", rows);
    }

    @DeleteMapping("/{venueId}/{productId}")
    public ResponseEntity<Void> remove(@PathVariable("venueId") int venueId, @PathVariable("productId") int productId) {
        db.mustUpdate("Inventory item", "DELETE FROM inventory WHERE venue_id = ? AND product_id = ?", venueId, productId);
        return ResponseEntity.noContent().build();
    }
}
