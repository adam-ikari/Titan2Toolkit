package com.titan2.toolkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ModuleUiInstrumentedTest {

    @Test
    public void featureToggleIsVisibleToConfigProvider() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences(FeatureFlags.PREFS,
                Context.MODE_PRIVATE);
        boolean previous = prefs.getBoolean(FeatureFlags.KEY_WORKSPACE_6_COLUMNS,
                FeatureFlags.DEFAULT_WORKSPACE_6_COLUMNS);
        prefs.edit().remove(FeatureFlags.KEY_WORKSPACE_6_COLUMNS).commit();
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                Switch toggle = findView(activity.findViewById(android.R.id.content), Switch.class,
                        activity.getString(R.string.feature_workspace_6_columns));
                assertNotNull(toggle);
                assertTrue(toggle.isChecked());
                toggle.performClick();
                assertFalse(toggle.isChecked());
            });

            Bundle values = context.getContentResolver().call(FeatureFlags.URI,
                    FeatureFlags.METHOD_GET, null, null);
            assertNotNull(values);
            assertFalse(values.getBoolean(FeatureFlags.KEY_WORKSPACE_6_COLUMNS, true));
        } finally {
            prefs.edit().putBoolean(FeatureFlags.KEY_WORKSPACE_6_COLUMNS, previous).commit();
        }
    }

    @Test
    public void folderWrittenThroughProviderRendersInModuleActivity() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences(FeatureFlags.PREFS,
                Context.MODE_PRIVATE);
        String previous = prefs.getString(FeatureFlags.KEY_ALL_APPS_FOLDERS,
                FeatureFlags.DEFAULT_ALL_APPS_FOLDERS);
        String json = "[{\"id\":\"ci-folder\",\"name\":\"CI 工具\","
                + "\"packages\":[\"com.android.settings\",\""
                + context.getPackageName() + "\"]}]";
        try {
            Bundle extras = new Bundle();
            extras.putString(FeatureFlags.EXTRA_FOLDERS_JSON, json);
            Bundle written = context.getContentResolver().call(FeatureFlags.URI,
                    FeatureFlags.METHOD_PUT_ALL_APPS_FOLDERS, null, extras);
            assertNotNull(written);
            assertTrue(written.getBoolean("ok", false));

            Bundle values = context.getContentResolver().call(FeatureFlags.URI,
                    FeatureFlags.METHOD_GET, null, null);
            assertNotNull(values);
            assertEquals(json, values.getString(FeatureFlags.KEY_ALL_APPS_FOLDERS));

            Intent intent = new Intent();
            intent.setComponent(new ComponentName(context.getPackageName(),
                    "com.titan2.toolkit.AllAppsFolderActivity"));
            intent.putExtra("titan2_folder_id", "ci-folder");
            try (ActivityScenario<AllAppsFolderActivity> scenario =
                    ActivityScenario.launch(intent)) {
                scenario.onActivity(activity -> {
                    TextView header = findView(activity.findViewById(android.R.id.content),
                            TextView.class, "CI 工具");
                    assertNotNull(header);
                    ListView list = findView(activity.findViewById(android.R.id.content),
                            ListView.class, null);
                    assertNotNull(list);
                    assertEquals(2, list.getAdapter().getCount());
                    assertEquals("com.android.settings",
                            list.getAdapter().getItem(0).toString());
                    assertEquals(context.getPackageName(),
                            list.getAdapter().getItem(1).toString());
                });
            }
        } finally {
            prefs.edit().putString(FeatureFlags.KEY_ALL_APPS_FOLDERS, previous).commit();
        }
    }

    private static <T extends View> T findView(View root, Class<T> type, String text) {
        if (type.isInstance(root)
                && (text == null || text.contentEquals(((TextView) root).getText()))) {
            return type.cast(root);
        }
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                T result = findView(group.getChildAt(i), type, text);
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }
}
