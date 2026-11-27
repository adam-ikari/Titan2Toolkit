package com.titan2.toolkit;

import static org.junit.Assert.assertFalse;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SystemServerTest {

    @Test
    public void imeLookupFailureDoesNotReportVisibleIme() throws Exception {
        setPrivate("sImeHeight", String.class.getMethod("length"));
        setPrivate("sWmInternal", new Object());

        assertFalse(SystemServer.isImeVisible());
    }

    private static void setPrivate(String name, Object value) throws Exception {
        Field field = SystemServer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }
}
