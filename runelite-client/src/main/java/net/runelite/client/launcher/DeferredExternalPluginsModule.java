package net.runelite.client.launcher;

import com.google.inject.AbstractModule;
import javax.inject.Singleton;
import net.runelite.client.plugins.microbot.externalplugins.DeferredLivePluginManager;
import net.runelite.client.plugins.microbot.externalplugins.DeferredMicrobotPluginManager;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManager;

/** Substitutes managers at existing injection points; upstream callers keep their original types. */
public final class DeferredExternalPluginsModule extends AbstractModule {
    @Override
    protected void configure() {
        bind(DeferredLivePluginManager.class).in(Singleton.class);
        bind(LivePluginManager.class).to(DeferredLivePluginManager.class);
        bind(DeferredMicrobotPluginManager.class).in(Singleton.class);
        bind(MicrobotPluginManager.class).to(DeferredMicrobotPluginManager.class);
    }
}
