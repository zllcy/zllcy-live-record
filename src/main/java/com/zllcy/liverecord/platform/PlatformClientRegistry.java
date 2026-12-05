package com.zllcy.liverecord.platform;

import com.zllcy.liverecord.domain.Platform;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Component
public class PlatformClientRegistry {

    private final Map<Platform, LivePlatformClient> clients;

    public PlatformClientRegistry(List<LivePlatformClient> clientList) {
        Map<Platform, LivePlatformClient> map = new EnumMap<>(Platform.class);
        for (LivePlatformClient client : clientList) {
            map.put(client.platform(), client);
        }
        this.clients = Map.copyOf(map);
    }

    public LivePlatformClient get(Platform platform) {
        LivePlatformClient client = clients.get(platform);
        if (client == null) {
            throw new PlatformException("暂不支持该平台: " + platform);
        }
        return client;
    }
}
