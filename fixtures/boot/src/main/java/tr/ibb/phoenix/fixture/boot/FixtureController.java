package tr.ibb.phoenix.fixture.boot;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class FixtureController {
    @GetMapping("/status")
    public Map<String, String> status() {
        Map<String, String> response = new LinkedHashMap<String, String>();
        response.put("application", "fixture-boot");
        response.put("status", "ok");
        return response;
    }

    @GetMapping("/greeting")
    public Map<String, String> greeting(
            @RequestParam(value = "name", defaultValue = "World") String name) {
        Map<String, String> response = new LinkedHashMap<String, String>();
        response.put("message", "Hello, " + name + "!");
        return response;
    }

    @GetMapping("/items")
    public List<String> items() {
        return Arrays.asList("phoenix", "jar", "recovery");
    }
}
