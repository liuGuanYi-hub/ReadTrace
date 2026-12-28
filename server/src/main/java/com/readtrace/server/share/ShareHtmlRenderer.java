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
    private static final String CONTENT_REPO_BASE =
            "https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/";
    private static final java.util.regex.Pattern SAFE_COVER_KEY_PATTERN =
            java.util.regex.Pattern.compile("(?i)^covers/[A-Za-z0-9._-]+$");
    private static final java.util.regex.Pattern SAFE_SHARE_TOKEN_PATTERN =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_-]{8,128}$");
    private static final java.util.Map<String, String> COVER_KEY_EXCEPTIONS =
            java.util.Map.of("covers/wiki_prototype.png", "covers/wiki_prototype.png");

    public String renderPage(String shareType, String title, JsonNode snapshot, long createdAtMs, int viewCount) {
        return renderPage(shareType, title, snapshot, createdAtMs, viewCount, null);
    }

    public String renderPage(String shareType, String title, JsonNode snapshot, long createdAtMs, int viewCount, String rawToken) {
        String content = switch (shareType) {
            case "exhibition" -> renderExhibition(snapshot);
            case "book" -> renderBook(snapshot);
            case "annual" -> renderAnnual(snapshot, rawToken);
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
                :root{--bg:#F2F0EB;--card:#FFFFFF;--soft:#FAF8F4;--ink:#1A1917;--muted:#6B6860;--accent:#2C2A27;--accent-text:#2C2A27;--divider:rgba(30,29,27,.08);--stroke:rgba(30,29,27,.07);--gold:#B46900;--radar-fill:rgba(44,42,39,.14);--radar-stroke:#2C2A27;--j0a:#EAE3D5;--j0b:#D9CBB4;--j0i:#3E3529;--j1a:#E0E6E0;--j1b:#C8D3C8;--j1i:#28362B;--j2a:#E5DFDA;--j2b:#D1C5BC;--j2i:#3B3028;--j3a:#DDE3EA;--j3b:#C5CFDC;--j3i:#253240;--badge-bg:rgba(22,20,18,.58)}
                @media (prefers-color-scheme:dark){:root{--bg:#0F0E0D;--card:#1B1A18;--soft:#23211E;--ink:#F3EFE8;--muted:#9C978E;--accent:#E6E0D6;--accent-text:#DFBF88;--divider:rgba(255,255,255,.10);--stroke:rgba(255,255,255,.08);--gold:#FFD60A;--radar-fill:rgba(223,191,136,.18);--radar-stroke:#DFBF88;--j0a:#332D24;--j0b:#211C16;--j0i:#E6D6BA;--j1a:#24312C;--j1b:#17201C;--j1i:#CDE0D5;--j2a:#2F2826;--j2b:#1D1817;--j2i:#E2CFC7;--j3a:#232B34;--j3b:#151A20;--j3i:#CBD8E6;--badge-bg:rgba(22,20,18,.68)}}
                *{box-sizing:border-box}
                body{margin:0;padding:36px 20px 64px;background:var(--bg);color:var(--ink);font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;line-height:1.65;-webkit-font-smoothing:antialiased}
                .wrap{max-width:720px;margin:0 auto}
                .eyebrow{font-size:11px;letter-spacing:.2em;color:var(--muted);text-transform:uppercase}
                h1{font-family:Georgia,"Songti SC","Noto Serif SC",serif;font-size:30px;line-height:1.25;margin:10px 0 8px;letter-spacing:.02em}
                .rule{width:36px;height:2px;background:var(--accent-text);opacity:.75;margin:14px 0 22px}
                .card{background:var(--card);border:1px solid var(--stroke);border-radius:20px;padding:22px 24px;margin-bottom:16px;box-shadow:0 6px 22px rgba(0,0,0,.04)}
                .work-card{display:flex;gap:16px;align-items:flex-start}
                .work-body{flex:1;min-width:0}
                .cover-frame{position:relative;width:82px;height:116px;flex-shrink:0;border-radius:9px;overflow:hidden;border:1px solid var(--stroke);box-shadow:0 4px 12px rgba(0,0,0,.08)}
                .cover-jacket{width:100%%;height:100%%;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:10px 5px;text-align:center}
                .jacket-0{background:linear-gradient(145deg,var(--j0a),var(--j0b));color:var(--j0i)}
                .jacket-1{background:linear-gradient(145deg,var(--j1a),var(--j1b));color:var(--j1i)}
                .jacket-2{background:linear-gradient(145deg,var(--j2a),var(--j2b));color:var(--j2i)}
                .jacket-3{background:linear-gradient(145deg,var(--j3a),var(--j3b));color:var(--j3i)}
                .jacket-title{font-family:Georgia,"Songti SC","Noto Serif SC",serif;font-size:11px;font-weight:700;line-height:1.32;text-wrap:balance;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
                .jacket-rule{width:16px;height:1px;background:currentColor;opacity:.45;margin:7px 0 5px}
                .jacket-author{font-size:9.5px;opacity:.75;max-width:100%%;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
                .cover-photo{position:absolute;inset:0;width:100%%;height:100%%;object-fit:cover;display:block}
                .index-badge{position:absolute;top:5px;left:5px;padding:1px 5px;border-radius:5px;background:var(--badge-bg);color:#fff;font-size:9.5px;font-weight:600;letter-spacing:.06em;line-height:1.45}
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
                .section-head{display:flex;align-items:baseline;justify-content:space-between;gap:12px;margin:22px 0 12px}
                .section-title{font-family:Georgia,"Songti SC",serif;font-size:17px;font-weight:700;margin:0}
                .annual-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
                .work-link{display:block;color:inherit;text-decoration:none;border-radius:16px;transition:transform .16s ease,border-color .16s ease}
                .work-link:hover{transform:translateY(-2px)}
                .mini-card{background:var(--card);border:1px solid var(--stroke);border-radius:16px;padding:14px;display:flex;gap:12px;align-items:flex-start;height:100%%;box-shadow:0 4px 16px rgba(0,0,0,.04)}
                .work-link:hover .mini-card{border-color:var(--accent-text)}
                .mini-card .cover-frame{width:64px;height:92px}
                .mini-meta{font-size:11.5px;color:var(--muted);margin-top:3px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
                .mini-comment{font-size:12px;color:var(--muted);margin:6px 0 0;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;line-height:1.45}
                .mini-cta{font-size:11.5px;color:var(--accent-text);margin-top:7px;display:inline-block;letter-spacing:.03em}
                .back-link{display:inline-flex;align-items:center;gap:6px;font-size:13px;color:var(--accent-text);text-decoration:none;margin-bottom:14px}
                .back-link:hover{text-decoration:underline}
                .footer{text-align:center;margin-top:34px;font-size:12px;color:var(--muted);letter-spacing:.04em}
                @media (max-width:560px){.annual-grid{grid-template-columns:1fr}}
                @media (max-width:480px){.work-card{gap:12px}.cover-frame{width:70px;height:100px}}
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
            int idx = 0;
            for (JsonNode b : books) {
                String bTitle = text(b, "title");
                String bAuthor = text(b, "author");
                String bCat = text(b, "category");
                String bCover = resolveCoverUrl(text(b, "coverUrl"));
                sb.append("<article class=\"card work-card\">");
                sb.append(renderCoverFrame(bTitle, bAuthor, bCover, idx));
                sb.append("<div class=\"work-body\">");
                sb.append("<div class=\"book-head\"><h2 class=\"book-title\">").append(escape(bTitle)).append("</h2>");
                if (b.has("rating") && b.get("rating").isNumber()) {
                    sb.append("<span class=\"score\">★ ").append(formatScore(b.get("rating").asDouble())).append("</span>");
                }
                sb.append("</div>");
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
                sb.append("</div></article>");
                idx++;
            }
        }
        return sb.toString();
    }

    private String renderBook(JsonNode snap) {
        String title = text(snap, "title");
        String author = text(snap, "author");
        String cat = text(snap, "category");
        String status = text(snap, "status");
        String cover = resolveCoverUrl(text(snap, "coverUrl"));
        StringBuilder sb = new StringBuilder();
        sb.append("<section class=\"card\"><div class=\"work-card\">");
        sb.append(renderCoverFrame(title, author, cover, 0));
        sb.append("<div class=\"work-body\">");
        sb.append("<div class=\"book-head\"><h2 class=\"book-title\">").append(escape(title)).append("</h2>");
        if (snap.has("rating") && snap.get("rating").isNumber()) {
            sb.append("<span class=\"score\">★ ").append(formatScore(snap.get("rating").asDouble())).append("</span>");
        }
        sb.append("</div>");
        sb.append("<div class=\"meta\" style=\"margin-top:6px\">")
                .append(escape(author.isEmpty() ? "未知创作者" : author))
                .append(cat.isEmpty() ? "" : " · " + escape(cat))
                .append(status.isEmpty() ? "" : " · " + escape(formatStatus(status)))
                .append("</div>");
        String shortComment = text(snap, "shortComment");
        if (!shortComment.isEmpty()) {
            sb.append("<blockquote class=\"quote\">").append(escape(shortComment)).append("</blockquote>");
        }
        String review = text(snap, "review");
        if (!review.isEmpty()) {
            sb.append("<p style=\"margin:14px 0 0\">").append(escape(review)).append("</p>");
        }
        sb.append("</div></div>");
        JsonNode mp = snap.path("mindprint");
        if (mp.isObject() && !mp.isEmpty()) {
            sb.append("<div class=\"soft\"><div class=\"eyebrow\" style=\"text-align:center\">六维阅读印记</div>")
                    .append(renderRadarSvg(mp))
                    .append("</div>");
        }
        sb.append("</section>");
        return sb.toString();
    }

    private String renderCoverFrame(String title, String author, String safeCoverUrl, int index) {
        String badge = String.format(Locale.ROOT, "%02d", index + 1);
        int paletteIdx = Math.floorMod(index, 4);
        String displayTitle = title.isEmpty() ? "精选作品" : title;
        String displayAuthor = author.isEmpty() ? "精选" : author;
        String photoTag = safeCoverUrl.isEmpty()
                ? ""
                : "<img class=\"cover-photo\" src=\"" + escape(safeCoverUrl) + "\" alt=\"" + escape(displayTitle) + "\" loading=\"lazy\" referrerpolicy=\"no-referrer\" />";
        return "<div class=\"cover-frame\">"
                + "<div class=\"cover-jacket jacket-" + paletteIdx + "\">"
                + "<div class=\"jacket-title\">" + escape(displayTitle) + "</div>"
                + "<div class=\"jacket-rule\"></div>"
                + "<div class=\"jacket-author\">" + escape(displayAuthor) + "</div>"
                + "</div>"
                + photoTag
                + "<span class=\"index-badge\">" + badge + "</span>"
                + "</div>";
    }

    /** 将预置 `covers/` 相对键映射为 readtrace-content CDN `.webp` 地址，同时严格过滤非 http(s) 与危险路径 */
    public static String resolveCoverUrl(String raw) {
        String safe = safeHttpUrl(raw);
        if (!safe.isEmpty()) return safe;
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.contains("..") || !SAFE_COVER_KEY_PATTERN.matcher(trimmed).matches()) {
            return "";
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        String normalized = COVER_KEY_EXCEPTIONS.getOrDefault(
                lower,
                trimmed.replaceAll("(?i)\\.(jpe?g|png)$", ".webp")
        );
        return CONTENT_REPO_BASE + normalized;
    }

    private static String safeHttpUrl(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return (lower.startsWith("https://") || lower.startsWith("http://")) ? trimmed : "";
    }

    public String renderAnnualWorkDetail(String annualTitle, String backPath, JsonNode workNode, long createdAtMs) {
        String bookTitle = text(workNode, "title");
        String displayTitle = bookTitle.isEmpty() ? "精选作品" : bookTitle;
        String safeBack = (backPath != null && backPath.startsWith("/s/")) ? backPath : "";
        String backLink = safeBack.isEmpty()
                ? ""
                : "<a class=\"back-link\" href=\"" + escape(safeBack) + "\">← 返回「" + escape(annualTitle) + "」</a>";
        String dateStr = DATE_FMT.format(Instant.ofEpochMilli(createdAtMs));
        return """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                <meta charset="UTF-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                <title>%s · %s · 阅痕 ReadTrace</title>
                <style>
                :root{--bg:#F2F0EB;--card:#FFFFFF;--soft:#FAF8F4;--ink:#1A1917;--muted:#6B6860;--accent:#2C2A27;--accent-text:#2C2A27;--divider:rgba(30,29,27,.08);--stroke:rgba(30,29,27,.07);--gold:#B46900;--radar-fill:rgba(44,42,39,.14);--radar-stroke:#2C2A27;--j0a:#EAE3D5;--j0b:#D9CBB4;--j0i:#3E3529;--j1a:#E0E6E0;--j1b:#C8D3C8;--j1i:#28362B;--j2a:#E5DFDA;--j2b:#D1C5BC;--j2i:#3B3028;--j3a:#DDE3EA;--j3b:#C5CFDC;--j3i:#253240;--badge-bg:rgba(22,20,18,.58)}
                @media (prefers-color-scheme:dark){:root{--bg:#0F0E0D;--card:#1B1A18;--soft:#23211E;--ink:#F3EFE8;--muted:#9C978E;--accent:#E6E0D6;--accent-text:#DFBF88;--divider:rgba(255,255,255,.10);--stroke:rgba(255,255,255,.08);--gold:#FFD60A;--radar-fill:rgba(223,191,136,.18);--radar-stroke:#DFBF88;--j0a:#332D24;--j0b:#211C16;--j0i:#E6D6BA;--j1a:#24312C;--j1b:#17201C;--j1i:#CDE0D5;--j2a:#2F2826;--j2b:#1D1817;--j2i:#E2CFC7;--j3a:#232B34;--j3b:#151A20;--j3i:#CBD8E6;--badge-bg:rgba(22,20,18,.68)}}
                *{box-sizing:border-box}
                body{margin:0;padding:36px 20px 64px;background:var(--bg);color:var(--ink);font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;line-height:1.65;-webkit-font-smoothing:antialiased}
                .wrap{max-width:720px;margin:0 auto}
                .eyebrow{font-size:11px;letter-spacing:.2em;color:var(--muted);text-transform:uppercase}
                h1{font-family:Georgia,"Songti SC","Noto Serif SC",serif;font-size:28px;line-height:1.25;margin:10px 0 8px;letter-spacing:.02em}
                .rule{width:36px;height:2px;background:var(--accent-text);opacity:.75;margin:14px 0 22px}
                .card{background:var(--card);border:1px solid var(--stroke);border-radius:20px;padding:22px 24px;margin-bottom:16px;box-shadow:0 6px 22px rgba(0,0,0,.04)}
                .work-card{display:flex;gap:16px;align-items:flex-start}
                .work-body{flex:1;min-width:0}
                .cover-frame{position:relative;width:82px;height:116px;flex-shrink:0;border-radius:9px;overflow:hidden;border:1px solid var(--stroke);box-shadow:0 4px 12px rgba(0,0,0,.08)}
                .cover-jacket{width:100%%;height:100%%;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:10px 5px;text-align:center}
                .jacket-0{background:linear-gradient(145deg,var(--j0a),var(--j0b));color:var(--j0i)}
                .jacket-1{background:linear-gradient(145deg,var(--j1a),var(--j1b));color:var(--j1i)}
                .jacket-2{background:linear-gradient(145deg,var(--j2a),var(--j2b));color:var(--j2i)}
                .jacket-3{background:linear-gradient(145deg,var(--j3a),var(--j3b));color:var(--j3i)}
                .jacket-title{font-family:Georgia,"Songti SC","Noto Serif SC",serif;font-size:11px;font-weight:700;line-height:1.32;text-wrap:balance;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
                .jacket-rule{width:16px;height:1px;background:currentColor;opacity:.45;margin:7px 0 5px}
                .jacket-author{font-size:9.5px;opacity:.75;max-width:100%%;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
                .cover-photo{position:absolute;inset:0;width:100%%;height:100%%;object-fit:cover;display:block}
                .index-badge{position:absolute;top:5px;left:5px;padding:1px 5px;border-radius:5px;background:var(--badge-bg);color:#fff;font-size:9.5px;font-weight:600;letter-spacing:.06em;line-height:1.45}
                .soft{background:var(--soft);border:1px solid var(--stroke);border-radius:14px;padding:16px 18px;margin-top:12px}
                .meta{font-size:12.5px;color:var(--muted)}
                .book-head{display:flex;align-items:baseline;justify-content:space-between;gap:12px}
                .book-title{font-family:Georgia,"Songti SC",serif;font-size:18px;font-weight:700;margin:0}
                .score{color:var(--gold);font-weight:700;font-size:14px;white-space:nowrap}
                .quote{margin:10px 0 0;padding-left:12px;border-left:2px solid var(--accent-text);color:var(--ink);font-size:14px}
                .radar-wrap{display:flex;justify-content:center;margin:18px 0 6px}
                .back-link{display:inline-flex;align-items:center;gap:6px;font-size:13px;color:var(--accent-text);text-decoration:none;margin-bottom:14px}
                .back-link:hover{text-decoration:underline}
                .footer{text-align:center;margin-top:34px;font-size:12px;color:var(--muted);letter-spacing:.04em}
                @media (max-width:480px){.work-card{gap:12px}.cover-frame{width:70px;height:100px}}
                </style>
                </head>
                <body>
                <main class="wrap">
                  %s
                  <div class="eyebrow">ARCHIVE ENTRY · 作品档案</div>
                  <h1>%s</h1>
                  <div class="meta">节选自「%s」· %s</div>
                  <div class="rule"></div>
                  %s
                  <footer class="footer">— 阅痕 ReadTrace · 记录看过的作品，也记录当时的自己 —</footer>
                </main>
                </body>
                </html>
                """.formatted(
                escape(displayTitle),
                escape(annualTitle),
                backLink,
                escape(displayTitle),
                escape(annualTitle),
                escape(dateStr),
                renderBook(workNode)
        );
    }

    private String renderAnnual(JsonNode snap, String rawToken) {
        StringBuilder sb = new StringBuilder();
        sb.append("<section class=\"card\">");
        int year = snap.path("year").asInt(0);
        if (year > 0) {
            sb.append("<div class=\"eyebrow\" style=\"margin-bottom:8px\">").append(year).append(" 年度统计</div>");
        }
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

        JsonNode topBooks = snap.path("topBooks");
        if (topBooks.isArray() && !topBooks.isEmpty()) {
            boolean linkEnabled = rawToken != null && SAFE_SHARE_TOKEN_PATTERN.matcher(rawToken).matches();
            sb.append("<section aria-label=\"精选高分作品\">");
            sb.append("<div class=\"section-head\"><h2 class=\"section-title\">精选高分作品</h2>")
                    .append("<span class=\"meta\">点击书衣查看作品档案</span></div>");
            sb.append("<div class=\"annual-grid\">");
            int idx = 0;
            for (JsonNode b : topBooks) {
                String bTitle = text(b, "title");
                String bAuthor = text(b, "author");
                String bCat = text(b, "category");
                String bCover = resolveCoverUrl(text(b, "coverUrl"));
                String comment = text(b, "shortComment");
                if (comment.isEmpty()) comment = text(b, "review");

                String inner = "<div class=\"mini-card\">"
                        + renderCoverFrame(bTitle, bAuthor, bCover, idx)
                        + "<div class=\"work-body\">"
                        + "<div class=\"book-head\"><h3 class=\"book-title\" style=\"font-size:15px\">" + escape(bTitle.isEmpty() ? "精选作品" : bTitle) + "</h3>"
                        + (b.has("rating") && b.get("rating").isNumber()
                        ? "<span class=\"score\" style=\"font-size:12.5px\">★ " + formatScore(b.get("rating").asDouble()) + "</span>"
                        : "")
                        + "</div>"
                        + ((!bAuthor.isEmpty() || !bCat.isEmpty())
                        ? "<div class=\"mini-meta\">" + escape(bAuthor.isEmpty() ? "未知创作者" : bAuthor)
                        + (bCat.isEmpty() ? "" : " · " + escape(bCat)) + "</div>"
                        : "")
                        + (!comment.isEmpty()
                        ? "<p class=\"mini-comment\">" + escape(comment) + "</p>"
                        : "")
                        + (linkEnabled ? "<span class=\"mini-cta\">查看详情 →</span>" : "")
                        + "</div></div>";

                if (linkEnabled) {
                    sb.append("<a class=\"work-link\" href=\"/s/")
                            .append(escape(rawToken))
                            .append("/work/")
                            .append(idx)
                            .append("\">")
                            .append(inner)
                            .append("</a>");
                } else {
                    sb.append(inner);
                }
                idx++;
            }
            sb.append("</div></section>");
        }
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

    private static String formatStatus(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "finished" -> "已完成";
            case "reading" -> "进行中";
            case "wishlist" -> "想看";
            case "paused" -> "搁置";
            case "dropped" -> "弃置";
            default -> raw;
        };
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
