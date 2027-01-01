package com.kooo.evcam;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** AutoCam 1.2.5: which installs were in use before there was a question to accept. */
public class ConsentTest {
    @Test public void a_new_install_was_not_in_use() {
        assertFalse(Consent.usedBefore(null));
        assertFalse(Consent.usedBefore(new String[0]));
        assertFalse("its own file does not count", Consent.usedBefore(new String[] { "consent.xml", "consent.xml.bak" }));
    }

    @Test public void an_updated_one_was() {
        assertTrue(Consent.usedBefore(new String[] { "app_config.xml" }));
        assertTrue(Consent.usedBefore(new String[] { "consent.xml", "app_config.xml" }));
    }
}
