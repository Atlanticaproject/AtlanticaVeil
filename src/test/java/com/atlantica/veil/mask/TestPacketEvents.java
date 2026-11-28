package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.NettyManager;

/**
 * The block state registry is a static PacketEvents table that normally needs
 * a running platform. The mapping loader only reads {@code getSettings()},
 * which the base class already provides, so a stub API is enough.
 */
final class TestPacketEvents {

    private static boolean installed;

    private TestPacketEvents() {
    }

    static synchronized void install() {
        if (installed || PacketEvents.getAPI() != null) {
            installed = true;
            return;
        }
        PacketEvents.setAPI(new StubApi());
        installed = true;
    }

    private static final class StubApi extends PacketEventsAPI<Object> {
        private final Object plugin = new Object();

        @Override
        public boolean isLoaded() {
            return false;
        }

        @Override
        public void init() {
        }

        @Override
        public boolean isInitialized() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public Object getPlugin() {
            return plugin;
        }

        @Override
        public ServerManager getServerManager() {
            return () -> ServerVersion.V_26_3;
        }

        @Override
        public ProtocolManager getProtocolManager() {
            return null;
        }

        @Override
        public PlayerManager getPlayerManager() {
            return null;
        }

        @Override
        public NettyManager getNettyManager() {
            return null;
        }

        @Override
        public ChannelInjector getInjector() {
            return null;
        }
    }
}
