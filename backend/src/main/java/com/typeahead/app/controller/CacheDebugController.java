package com.typeahead.app.controller;

import com.typeahead.app.cache.CacheRouterService;
import org.springframework.web.bind.annotation.*;

@RestController
public class CacheDebugController {

    private final CacheRouterService cacheRouter;

    public CacheDebugController(CacheRouterService cacheRouter) {
        this.cacheRouter = cacheRouter;
    }

    /**
     * GET /cache/debug?prefix=<prefix>&recency=true|false
     *
     * Shows exactly which logical Redis node owns this prefix key
     * (per the consistent-hashing ring) and whether the key currently
     * exists in that node's cache (hit/miss), without mutating any state.
     */
    @GetMapping("/cache/debug")
    public CacheRouterService.DebugInfo debug(
            @RequestParam String prefix,
            @RequestParam(required = false, defaultValue = "false") boolean recency) {
        String mode = recency ? "recency" : "basic";
        return cacheRouter.debugRoute(mode, prefix.trim().toLowerCase());
    }
}
