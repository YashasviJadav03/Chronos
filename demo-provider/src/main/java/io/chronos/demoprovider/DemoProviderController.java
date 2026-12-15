package io.chronos.demoprovider;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/provider")
public class DemoProviderController {

    private final DemoProviderService service;

    public DemoProviderController(DemoProviderService service) {
        this.service = service;
    }

    @PostMapping("/inventory/reserve")
    public Map<String, Object> reserve(@RequestBody Map<String, Object> body) {
        String effectKey = String.valueOf(body.get("effectKey"));
        String sku = String.valueOf(body.getOrDefault("sku", "SKU-1"));
        int qty = ((Number) body.getOrDefault("qty", 1)).intValue();
        return service.reserveInventory(effectKey, sku, qty);
    }

    @PostMapping("/inventory/release")
    public Map<String, Object> release(@RequestBody Map<String, Object> body) {
        String effectKey = String.valueOf(body.get("effectKey"));
        String sku = String.valueOf(body.getOrDefault("sku", "SKU-1"));
        int qty = ((Number) body.getOrDefault("qty", 1)).intValue();
        return service.releaseInventory(effectKey, sku, qty);
    }

    @PostMapping("/payment/charge")
    public Map<String, Object> charge(@RequestBody Map<String, Object> body) {
        String effectKey = String.valueOf(body.get("effectKey"));
        long amount = ((Number) body.getOrDefault("amount", 100)).longValue();
        return service.chargePayment(effectKey, amount);
    }

    @PostMapping("/payment/refund")
    public Map<String, Object> refund(@RequestBody Map<String, Object> body) {
        String effectKey = String.valueOf(body.get("effectKey"));
        long amount = ((Number) body.getOrDefault("amount", 100)).longValue();
        return service.refundPayment(effectKey, amount);
    }
}
