package com.zllcy.liverecord.web.api;

import com.zllcy.liverecord.service.SettingsService;
import com.zllcy.liverecord.web.api.dto.SettingsUpdateRequest;
import com.zllcy.liverecord.web.api.dto.SettingsView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
public class SettingsApiController {

    private final SettingsService settingsService;

    public SettingsApiController(SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @GetMapping
    public SettingsView get() {
        return settingsService.view();
    }

    @PutMapping
    public SettingsView update(@Valid @RequestBody SettingsUpdateRequest request) {
        return settingsService.update(request);
    }
}
