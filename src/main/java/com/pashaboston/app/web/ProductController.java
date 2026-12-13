package com.pashaboston.app.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.pashaboston.app.support.ApiException;
import com.pashaboston.app.support.Db;

/** The alcohol catalog (products) and the distributors that supply it. */
@RestController
@RequestMapping("/api")
public class ProductController {

    private final Db db;
    public ProductController(Db db) { this.db = db; }

    static final String[] CATEGORIES = {"VODKA", "TEQUILA", "WHISKEY", "COGNAC", "RUM", "GIN",
                                        "CHAMPAGNE", "WINE", "BEER", "MIXER"};

    public record ProductRequest(String name, String brand, String category, Integer bottleSizeMl,
                                 Double unitCost, Double bottlePrice, Integer supplierId) {}
    public record SupplierRequest(String name, String contactName, String phone, String email) {}

    private static final String PRODUCT_SELECT = """
        SELECT p.product_id, p.name, p.brand, p.category, p.bottle_size_ml, p.unit_cost, p.bottle_price,
               ROUND(100 * (1 - p.unit_cost / NULLIF(p.bottle_price, 0)), 1) AS margin_pct,
               p.supplier_id, s.name AS supplier_name,
               (SELECT COALESCE(SUM(i.qty_on_hand), 0) FROM inventory i WHERE i.product_id = p.product_id) AS total_on_hand
        FROM product p JOIN supplier s ON s.supplier_id = p.supplier_id
        """;

    // ------------------------------ products ------------------------------

    @GetMapping("/products")
    public List<Map<String, Object>> products(@RequestParam(value = "category", required = false) String category) {
        if (category == null || category.isBlank())
            return db.list(PRODUCT_SELECT + " ORDER BY p.category, p.bottle_price DESC");
        return db.list(PRODUCT_SELECT + " WHERE p.category = ? ORDER BY p.bottle_price DESC",
                       Db.oneOf(category, "category", CATEGORIES));
    }

    @GetMapping("/products/{id}")
    public Map<String, Object> product(@PathVariable("id") int id) {
        return db.one("Product " + id, PRODUCT_SELECT + " WHERE p.product_id = ?", id);
    }

    @PostMapping("/products")
    public ResponseEntity<Map<String, Object>> createProduct(@RequestBody ProductRequest r) {
        long id = db.insert("""
            INSERT INTO product (name, brand, category, bottle_size_ml, unit_cost, bottle_price, supplier_id)
            VALUES (?, ?, ?, ?, ?, ?, ?)""", productValues(r));
        return ResponseEntity.status(HttpStatus.CREATED).body(product((int) id));
    }

    @PutMapping("/products/{id}")
    public Map<String, Object> updateProduct(@PathVariable("id") int id, @RequestBody ProductRequest r) {
        Object[] v = productValues(r);
        db.mustUpdate("Product " + id, """
            UPDATE product SET name = ?, brand = ?, category = ?, bottle_size_ml = ?, unit_cost = ?,
                               bottle_price = ?, supplier_id = ?
            WHERE product_id = ?""", v[0], v[1], v[2], v[3], v[4], v[5], v[6], id);
        return product(id);
    }

    @DeleteMapping("/products/{id}")
    public ResponseEntity<Void> deleteProduct(@PathVariable("id") int id) {
        db.mustUpdate("Product " + id, "DELETE FROM product WHERE product_id = ?", id);
        return ResponseEntity.noContent().build();
    }

    private static Object[] productValues(ProductRequest r) {
        double cost = Db.required(r.unitCost(), "unitCost");
        double price = Db.required(r.bottlePrice(), "bottlePrice");
        if (cost < 0 || price < 0) throw ApiException.badRequest("Prices can't be negative");
        return new Object[] {
            Db.required(r.name(), "name").trim(), Db.required(r.brand(), "brand").trim(),
            Db.oneOf(r.category(), "category", CATEGORIES), Db.positive(r.bottleSizeMl(), "bottleSizeMl"),
            cost, price, Db.required(r.supplierId(), "supplierId")
        };
    }

    // ------------------------------ suppliers ------------------------------

    private static final String SUPPLIER_SELECT = """
        SELECT s.supplier_id, s.name, s.contact_name, s.phone, s.email,
               (SELECT COUNT(*) FROM product p WHERE p.supplier_id = s.supplier_id) AS products
        FROM supplier s
        """;

    @GetMapping("/suppliers")
    public List<Map<String, Object>> suppliers() {
        return db.list(SUPPLIER_SELECT + " ORDER BY s.name");
    }

    @GetMapping("/suppliers/{id}")
    public Map<String, Object> supplier(@PathVariable("id") int id) {
        return db.one("Supplier " + id, SUPPLIER_SELECT + " WHERE s.supplier_id = ?", id);
    }

    @PostMapping("/suppliers")
    public ResponseEntity<Map<String, Object>> createSupplier(@RequestBody SupplierRequest r) {
        long id = db.insert("INSERT INTO supplier (name, contact_name, phone, email) VALUES (?, ?, ?, ?)",
                Db.required(r.name(), "name"), Db.required(r.contactName(), "contactName"),
                Db.required(r.phone(), "phone"), Db.required(r.email(), "email"));
        return ResponseEntity.status(HttpStatus.CREATED).body(supplier((int) id));
    }

    @PutMapping("/suppliers/{id}")
    public Map<String, Object> updateSupplier(@PathVariable("id") int id, @RequestBody SupplierRequest r) {
        db.mustUpdate("Supplier " + id,
                "UPDATE supplier SET name = ?, contact_name = ?, phone = ?, email = ? WHERE supplier_id = ?",
                Db.required(r.name(), "name"), Db.required(r.contactName(), "contactName"),
                Db.required(r.phone(), "phone"), Db.required(r.email(), "email"), id);
        return supplier(id);
    }

    @DeleteMapping("/suppliers/{id}")
    public ResponseEntity<Void> deleteSupplier(@PathVariable("id") int id) {
        db.mustUpdate("Supplier " + id, "DELETE FROM supplier WHERE supplier_id = ?", id);
        return ResponseEntity.noContent().build();
    }
}
