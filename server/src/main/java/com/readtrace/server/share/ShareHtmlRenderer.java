package com.readtrace.server.share;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 零 JS 框架、严格转义防 XSS 的静态只读分享页渲染器。
 * 视觉对齐 DESIGN.md「素墨温纸（日）/ 曜炭古铜（夜）」自适应配色。
 */
@Component
public class ShareHtmlRenderer {

    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.of("Asia/Shanghai"));

    public String renderPage(String shareType, String title, JsonNode snapshot, long createdAtMs, int viewCount) {
        String content = switch (shareType) {
            case "exhibition" -> renderExhibition(snapshot);
            case "book" -> renderBook(snapshot);
            case "annual" -> renderAnnual(snapshot);
            default -> "<p class=\"muted\">暂不支持该分享类型。</p>";
        };
        String badgeLabel = switch (shareType) {
            case "exhibition" -> "CURATED EXHIBITION · 展厅";
            case "book" -> "ARCHIVE ENTRY · 作品档案";
            case "annual" -> "ANNUAL REPORT · 年度回顾";
            default -> "READTRACE";
        };
        String dateStr = DATE_FMT.format(Instant.ofEpochMilli(createdAtMs));
        return """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                <meta charset="UTF-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                <title>%s · 阅痕 ReadTrace</title>
                <style>
                :root{--bg:#F2F0EB;--card:#FFFFFF;--soft:#FAF8F4;--ink:#1A1917;--muted:#6B6860;--accent:#2C2A27;--accent-text:#2C2A27;--divider:rgba(30,29,27,.08);--stroke:rgba(30,29,27,.07);--gold:#B46900;--radar-fill:rgba(44,42,39,.14);--radar-stroke:#2C2A27}
                @media (prefers-color-scheme:dark){:root{--bg:#0F0E0D;--card:#1B1A18;--soft:#23211E;--ink:#F3EFE8;--muted:#9C978E;--accent:#E6E0D6;--accent-text:#DFBF88;--divider:rgba(255,255,255,.10);--stroke:rgba(255,255,255,.08);--gold:#FFD60A;--radar-fill:rgba(223,191,136,.18);--radar-stroke:#DFBF88}}
                *{box-sizing:border-box}
                body{margin:0;padding:36px 20px 64px;background:var(--bg);color:var(--ink);font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;line-height:1.65;-webkit-font-smoothing:antialiased}
                .wrap{max-width:720px;margin:0 auto}
                .eyebrow{font-size:11px;letter-spacing:.2em;color:var(--muted);text-transform:uppercase}
                h1{font-family:Georgia,"Songti SC","Noto Serif SC",serif;font-size:30px;line-height:1.25;margin:10px 0 8px;letter-spacing:.02em}
                .rule{width:36px;height:2px;background:var(--accent-text);opacity:.75;margin:14px 0 22px}
                .card{background:var(--card);border:1px solid var(--stroke);border-radius:20px;padding:22px 24px;margin-bottom:16px;box-shadow:0 6px 22px rgba(0,0,0,.04)}
                .soft{background:var(--soft);border:1px solid var(--stroke);border-radius:14px;padding:16px 18px;margin-top:12px}
                .muted{color:var(--muted);font-size:13.5px}
                .meta{font-size:12.5px;color:var(--muted)}
                .tags{display:flex;flex-wrap:wrap;gap:8px;margin-top:14px}
                .tag{font-size:12px;padding:3px 10px;border-radius:999px;background:var(--soft);border:1px solid var(--divider);color:var(--muted)}
                .book-head{display:flex;align-items:baseline;justify-content:space-between;gap:12px}
                .book-title{font-family:Georgia,"Songti SC",serif;font-size:18px;font-weight:700;margin:0}
                .score{color:var(--gold);font-weight:700;font-size:14px;white-space:nowrap}
                .quote{margin:10px 0 0;padding-left:12px;border-left:2px solid var(--accent-text);color:var(--ink);font-size:14px}
                .stats{display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:12px;margin-top:14px}
                .stat{background:var(--soft);border-radius:14px;padding:14px;text-align:center}
                .stat b{display:block;font-size:22px;font-family:Georgia,serif}
                .stat span{font-size:12px;color:var(--muted)}
                .radar-wrap{display:flex;justify-content:center;margin:18px 0 6px}
                .footer{text-align:center;margin-top:34px;font-size:12px;color:var(--muted);letter-spacing:.04em}
                </style>
                </head>
                <body>
                <main class="wrap">
                  <div class="eyebrow">%s</div>
                  <h1>%s</h1>
                  <div class="meta">由阅痕只读快照生成 · %s · 阅览 %d 次</div>
                  <div class="rule"></div>
                  %s
                  <footer class="footer">— 阅痕 ReadTrace · 记录看过的作品，也记录当时的自己 —</footer>
                </main>
                </body>
                </html>
                """.formatted(
                escape(title),
                escape(badgeLabel),
                escape(title),
                escape(dateStr),
                viewCount,
                content
        );
    }

    public String renderNotice(String title, String message) {
        return """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                <meta charset="UTF-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                <title>%s · 阅痕 ReadTrace</title>
                <style>
                :root{--bg:#F2F0EB;--card:#FFFFFF;--ink:#1A1917;--muted:#6B6860;--stroke:rgba(30,29,27,.08)}
                @media (prefers-color-scheme:dark){:root{--bg:#0F0E0D;--card:#1B1A18;--ink:#F3EFE8;--muted:#9C978E;--stroke:rgba(255,255,255,.08)}}
                body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:var(--bg);color:var(--ink);font-family:-apple-system,BlinkMacSystemFont,"PingFang SC",sans-serif;padding:24px}
                .box{max-width:420px;width:100%%;background:var(--card);border:1px solid var(--stroke);border-radius:20px;padding:34px 28px;text-align:center}
                h1{font-family:Georgia,"Songti SC",serif;font-size:22px;margin:0 0 10px}
                p{color:var(--muted);font-size:14px;margin:0;line-height:1.6}
                </style>
                </head>
                <body><div class="box"><h1>%s</h1><p>%s</p></div></body>
                </html>
                """.formatted(escape(title), escape(title), escape(message));
    }

    private String renderExhibition(JsonNode snap) {
        StringBuilder sb = new StringBuilder();
        sb.append("<section class=\"card\">");
        String author = text(snap, "authorName");
        String desc = text(snap, "themeDescription");
        if (!author.isEmpty()) {
            sb.append("<div class=\"meta\">策展人：").append(escape(author)).append("</div>");
        }
        if (!desc.isEmpty()) {
            sb.append("<p style=\"margin:10px 0 0\">").append(escape(desc)).append("</p>");
        }
        JsonNode tags = snap.path("tags");
        if (tags.isArray() && !tags.isEmpty()) {
            sb.append("<div class=\"tags\">");
            for (JsonNode t : tags) {
                String val = t.asText("").trim();
                if (!val.isEmpty()) sb.append("<span class=\"tag\">").append(escape(val)).append("</span>");
            }
            sb.append("</div>");
        }
        sb.append("</section>");

        JsonNode books = snap.path("curatedBooks");
        if (books.isArray()) {
            for (JsonNode b : books) {
                sb.append("<article class=\"card\">");
                sb.append("<div class=\"book-head\"><h2 class=\"book-title\">").append(escape(text(b, "title"))).append("</h2>");
                if (b.has("rating") && b.get("rating").isNumber()) {
                    sb.append("<span class=\"score\">★ ").append(formatScore(b.get("rating").asDouble())).append("</span>");
                }
                sb.append("</div>");
                String bAuthor = text(b, "author");
                String bCat = text(b, "category");
                if (!bAuthor.isEmpty() || !bCat.isEmpty()) {
                    sb.append("<div class=\"meta\" style=\"margin-top:4px\">")
                            .append(escape(bAuthor.isEmpty() ? "佚名" : bAuthor))
                            .append(bCat.isEmpty() ? "" : " · " + escape(bCat))
                            .append("</div>");
                }
                String comment = text(b, "shortComment");
                if (comment.isEmpty()) comment = text(b, "review");
                if (!comment.isEmpty()) {
                    sb.append("<blockquote class=\"quote\">").append(escape(comment)).append("</blockquote>");
                }
                sb.append("</article>");
            }
        }
        return sb.toString();
    }

    private String renderBook(JsonNode snap) {
        StringBuilder sb = new StringBuilder();
        sb.append("<section class=\"card\">");
        sb.append("<div class=\"book-head\"><h2 class=\"book-title\">").append(escape(text(snap, "title"))).append("</h2>");
        if (snap.has("rating") && snap.get("rating").isNumber()) {
            sb.append("<span class=\"score\">★ ").append(formatScore(snap.get("rating").asDouble())).append("</span>");
        }
        sb.append("</div>");
        String author = text(snap, "author");
        String cat = text(snap, "category");
        String status = text(snap, "status");
        sb.append("<div class=\"meta\" style=\"margin-top:6px\">")
                .append(escape(author.isEmpty() ? "未知创作者" : author))
                .append(cat.isEmpty() ? "" : " · " + escape(cat))
                .append(status.isEmpty() ? "" : " · " + escape(status))
                .append("</div>");
        String shortComment = text(snap, "shortComment");
        if (!shortComment.isEmpty()) {
            sb.append("<blockquote class=\"quote\">").append(escape(shortComment)).append("</blockquote>");
        }
        String review = text(snap, "review");
        if (!review.isEmpty()) {
            sb.append("<p style=\"margin:14px 0 0\">").append(escape(review)).append("</p>");
        }
        JsonNode mp = snap.path("mindprint");
        if (mp.isObject() && !mp.isEmpty()) {
            sb.append("<div class=\"soft\"><div class=\"eyebrow\" style=\"text-align:center\">六维阅读印记</div>")
                    .append(renderRadarSvg(mp))
                    .append("</div>");
        }
        sb.append("</section>");
        return sb.toString();
    }

    private String renderAnnual(JsonNode snap) {
        StringBuilder sb = new StringBuilder();
        sb.append("<section class=\"card\">");
        sb.append("<div class=\"stats\">");
        sb.append("<div class=\"stat\"><b>").append(snap.path("totalBooks").asInt(0)).append("</b><span>收录作品</span></div>");
        sb.append("<div class=\"stat\"><b>").append(snap.path("finishedBooks").asInt(0)).append("</b><span>已读完</span></div>");
        sb.append("<div class=\"stat\"><b>").append(snap.path("totalNotes").asInt(0)).append("</b><span>随想笔记</span></div>");
        sb.append("</div>");
        JsonNode mp = snap.path("avgMindprint");
        if (mp.isObject() && !mp.isEmpty()) {
            sb.append("<div class=\"soft\"><div class=\"eyebrow\" style=\"text-align:center\">平均六维偏好</div>")
                    .append(renderRadarSvg(mp))
                    .append("</div>");
        }
        sb.append("</section>");
        return sb.toString();
    }

    private String renderRadarSvg(JsonNode mp) {
        String[] labels = {"思想", "文笔", "情感", "逻辑", "门槛", "治愈"};
        double[] values = {
                clamp(mp.path("depthScore").asDouble(0)),
                clamp(mp.path("artistryScore").asDouble(0)),
                clamp(mp.path("emotionScore").asDouble(0)),
                clamp(mp.path("logicScore").asDouble(0)),
                clamp(mp.path("difficultyScore").asDouble(0)),
                clamp(mp.path("healingScore").asDouble(0)),
        };
        double cx = 140, cy = 126, r = 82;
        StringBuilder grid = new StringBuilder();
        for (int ring = 1; ring <= 3; ring++) {
            double rr = r * ring / 3.0;
            grid.append("<polygon points=\"").append(polyPoints(cx, cy, rr, null))
                    .append("\" fill=\"none\" stroke=\"var(--divider)\" stroke-width=\"1\"/>");
        }
        StringBuilder axes = new StringBuilder();
        StringBuilder texts = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            double angle = Math.toRadians(-90 + i * 60);
            double x = cx + r * Math.cos(angle);
            double y = cy + r * Math.sin(angle);
            double tx = cx + (r + 22) * Math.cos(angle);
            double ty = cy + (r + 22) * Math.sin(angle) + 4;
            axes.append(String.format(Locale.ROOT,
                    "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"var(--divider)\" stroke-width=\"1\"/>",
                    cx, cy, x, y));
            texts.append(String.format(Locale.ROOT,
                    "<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" fill=\"var(--muted)\" font-size=\"11\">%s %s</text>",
                    tx, ty, labels[i], formatScore(values[i])));
        }
        String dataPoly = "<polygon points=\"" + polyPoints(cx, cy, r, values)
                + "\" fill=\"var(--radar-fill)\" stroke=\"var(--radar-stroke)\" stroke-width=\"2\"/>";
        return "<div class=\"radar-wrap\"><svg viewBox=\"0 0 280 256\" width=\"280\" height=\"256\" role=\"img\" aria-label=\"六维雷达图\">"
                + grid + axes + dataPoly + texts + "</svg></div>";
    }

    private String polyPoints(double cx, double cy, double r, double[] scores) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            double angle = Math.toRadians(-90 + i * 60);
            double ratio = scores == null ? 1.0 : (scores[i] / 10.0);
            double x = cx + r * ratio * Math.cos(angle);
            double y = cy + r * ratio * Math.sin(angle);
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.ROOT, "%.1f,%.1f", x, y));
        }
        return sb.toString();
    }

    private static double clamp(double v) {
        return Math.max(0.0, Math.min(10.0, v));
    }

    private static String formatScore(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return "";
        return node.get(field).asText("").trim();
    }

    /** 严格转义全部 HTML 关键字符，杜绝存储型 XSS */
    public static String escape(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
