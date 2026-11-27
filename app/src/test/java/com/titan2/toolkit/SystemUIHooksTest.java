package com.titan2.toolkit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;

/** The split-shade switch must travel through the existing provider/config chain. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SystemUIHooksTest {

    @Before
    public void resetConfigCache() throws Exception {
        Field lastRead = RemoteConfig.class.getDeclaredField("sLastRead");
        lastRead.setAccessible(true);
        lastRead.setLong(null, -10_000L);
        Field split = RemoteConfig.class.getDeclaredField("sQsNotificationSplit");
        split.setAccessible(true);
        split.setBoolean(null, FeatureFlags.DEFAULT_QS_NOTIFICATION_SPLIT);
        Field ninetyTen = RemoteConfig.class.getDeclaredField("sNinetyTenSplit");
        ninetyTen.setAccessible(true);
        ninetyTen.setBoolean(null, FeatureFlags.DEFAULT_NINETY_TEN_SPLIT);
    }

    @Test
    public void providerReportsSplitSwitchOffByDefault() {
        Bundle values = values();
        assertFalse(values.getBoolean(FeatureFlags.KEY_QS_NOTIFICATION_SPLIT, true));
        assertFalse(RemoteConfig.qsNotificationSplit(context()));
    }

    @Test
    public void enabledPreferenceIsVisibleToHookedProcess() {
        prefs().edit().putBoolean(FeatureFlags.KEY_QS_NOTIFICATION_SPLIT, true).commit();
        assertTrue(values().getBoolean(FeatureFlags.KEY_QS_NOTIFICATION_SPLIT, false));
        assertTrue(RemoteConfig.qsNotificationSplit(context()));
    }

    @Test
    public void providerReportsNinetyTenSplitOffByDefault() {
        Bundle values = values();
        assertFalse(values.getBoolean(FeatureFlags.KEY_NINETY_TEN_SPLIT, true));
        assertFalse(RemoteConfig.ninetyTenSplit(context()));
    }

    @Test
    public void enabledNinetyTenSplitPreferenceIsVisibleToHookedProcess() {
        prefs().edit().putBoolean(FeatureFlags.KEY_NINETY_TEN_SPLIT, true).commit();
        assertTrue(values().getBoolean(FeatureFlags.KEY_NINETY_TEN_SPLIT, false));
        assertTrue(RemoteConfig.ninetyTenSplit(context()));
    }

    private static Bundle values() {
        return context().getContentResolver().call(
                FeatureFlags.URI, FeatureFlags.METHOD_GET, null, null);
    }

    private static SharedPreferences prefs() {
        return context().getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE);
    }

    private static Context context() {
        return RuntimeEnvironment.getApplication();
    }
}
