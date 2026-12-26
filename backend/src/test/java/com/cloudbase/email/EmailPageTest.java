package com.cloudbase.email;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Names and service names come from users, so nothing in them may become markup in somebody's mail. */
class EmailPageTest {

    @Test
    void everythingWrittenIntoAnEmailIsEscaped() {
        String attack = "<img src=x onerror=\"alert('x')\">";
        String html = EmailPage.titled(attack).text(attack).point(attack, attack).note(attack).code(attack)
                .button(attack, "https://app.test/?a=1&b=\"><script>").html();
        assertFalse(html.contains("<img"), html);
        assertFalse(html.contains("<script"), html);
        assertTrue(html.contains("https://app.test/?a=1&amp;b=&quot;&gt;&lt;script&gt;"));
    }

    @Test
    void percentSignsInTextAreJustText() {
        assertTrue(EmailPage.titled("100%").text("50% of %s").code("%d").html().contains("50% of %s"));
    }
}
