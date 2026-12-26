package com.cloudbase.email;

/**
 * One email in CloudBase's look, built top to bottom. Mail programs ignore style sheets, so every style is inline;
 * the colours are those of the web app (frontend/src/styles/_tokens.scss). Text given to it is escaped.
 */
final class EmailPage {

    private static final String INK = "#26231f";
    private static final String TEXT = "#4d4841";
    private static final String MUTED = "#69635a";
    private static final String PAGE = "#f2efea";
    private static final String PAPER = "#fffdfa";
    private static final String LINE = "#dad3c8";
    private static final String SIGNAL = "#d98a56";
    private static final String FONT = "'IBM Plex Sans',Segoe UI,Helvetica,Arial,sans-serif";
    private static final String CODE_FONT = "'IBM Plex Mono',Menlo,Consolas,monospace";

    private final String title;
    private final StringBuilder body = new StringBuilder();

    private EmailPage(String title) {
        this.title = title;
    }

    static EmailPage titled(String title) {
        return new EmailPage(title);
    }

    EmailPage text(String text) {
        return paragraph(16, TEXT, escape(text));
    }

    /** A sentence that opens with its point in bold. */
    EmailPage point(String bold, String rest) {
        return paragraph(16, TEXT, "<strong style=\"color:" + INK + "\">" + escape(bold) + "</strong>" + escape(rest));
    }

    /** What matters less: when a link expires, or that the message can be ignored. */
    EmailPage note(String text) {
        return paragraph(14, MUTED, escape(text));
    }

    EmailPage button(String label, String href) {
        body.append("""
                <table role="presentation" cellspacing="0" cellpadding="0" style="margin:8px 0 24px"><tr>
                  <td style="background:%s;border:1px solid %s;border-radius:3px">
                    <a href="%s" style="display:inline-block;padding:12px 20px;font-family:%s;font-size:15px;font-weight:600;color:%s;text-decoration:none">%s</a>
                  </td>
                </tr></table>
                """.formatted(SIGNAL, INK, escape(href), FONT, INK, escape(label)));
        return this;
    }

    /** A code to copy, large enough to read off a phone. */
    EmailPage code(String code) {
        body.append("""
                <p style="margin:0 0 20px;padding:18px 12px;background:%s;border:1px solid %s;border-radius:3px;text-align:center;font-family:%s;font-size:32px;font-weight:600;letter-spacing:0.24em;color:%s">%s</p>
                """.formatted(PAGE, LINE, CODE_FONT, INK, escape(code)));
        return this;
    }

    private EmailPage paragraph(int size, String colour, String html) {
        body.append("<p style=\"margin:0 0 16px;font-size:%dpx;line-height:1.6;color:%s\">%s</p>\n"
                .formatted(size, colour, html));
        return this;
    }

    String html() {
        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width,initial-scale=1">
                  <title>%s</title>
                </head>
                <body style="margin:0;padding:0;background:%s">
                  <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="background:%s;padding:32px 12px"><tr><td align="center">
                    <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="max-width:560px;background:%s;border:1px solid %s;border-radius:3px">
                      <tr><td style="padding:20px 28px;border-bottom:1px solid %s;font-family:%s;font-size:17px;font-weight:600;color:%s">CloudBase</td></tr>
                      <tr><td style="padding:28px 28px 12px;font-family:%s">
                        <h1 style="margin:0 0 16px;font-size:24px;line-height:1.3;font-weight:600;color:%s">%s</h1>
                        %s
                      </td></tr>
                      <tr><td style="padding:16px 28px 24px;border-top:1px solid %s;font-family:%s;font-size:13px;line-height:1.5;color:%s">
                        Sent automatically by CloudBase. Replies are not read.
                      </td></tr>
                    </table>
                  </td></tr></table>
                </body>
                </html>
                """.formatted(escape(title), PAGE, PAGE, PAPER, LINE, LINE, FONT, INK, FONT, INK, escape(title), body,
                LINE, FONT, MUTED);
    }

    private static String escape(String value) {
        return value == null ? "" : value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
