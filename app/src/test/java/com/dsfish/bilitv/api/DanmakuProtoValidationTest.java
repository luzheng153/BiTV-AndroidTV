package com.dsfish.bilitv.api;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/**
 * 回归测试：seg.so 返回 HTTP 200 的 JSON/HTML 错误或截断数据时必须抛异常（触发 list.so 回退），
 * 不能静默返回空列表导致第 1 段误判为空而不回退、后续分段全部空跑。
 */
public class DanmakuProtoValidationTest {

    private static byte[] varint(long v) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long x = v;
        while ((x & ~0x7FL) != 0) {
            out.write((int) ((x & 0x7F) | 0x80));
            x >>>= 7;
        }
        out.write((int) x);
        return out.toByteArray();
    }

    private static byte[] elem(long timeMs, String content) throws Exception {
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        inner.write(varint((2 << 3) | 0));           // progress field 2 wire 0
        inner.write(varint(timeMs));
        inner.write(varint((3 << 3) | 0));           // mode field 3 wire 0
        inner.write(varint(1));
        byte[] txt = content.getBytes("UTF-8");
        inner.write(varint((7 << 3) | 2));           // content field 7 wire 2
        inner.write(varint(txt.length));
        inner.write(txt);

        byte[] body = inner.toByteArray();
        ByteArrayOutputStream outer = new ByteArrayOutputStream();
        outer.write(0x0A);                            // elems field 1 wire 2
        outer.write(varint(body.length));
        outer.write(body);
        return outer.toByteArray();
    }

    @Test
    public void validProtobufSegmentParsesNormally() throws Exception {
        byte[] a = elem(12_500L, "好耶");
        byte[] b = elem(90_000L, "前方高能");
        byte[] both = new byte[a.length + b.length];
        System.arraycopy(a, 0, both, 0, a.length);
        System.arraycopy(b, 0, both, a.length, b.length);

        List<Danmaku.Item> items = Danmaku.parseProto(both);
        assertEquals(2, items.size());
        assertEquals(12_500L, items.get(0).timeMs);
        assertEquals("好耶", items.get(0).text);
        assertEquals("前方高能", items.get(1).text);

        // proto3 空消息编码为 0 字节，属于合法空段
        assertEquals(0, Danmaku.parseProto(new byte[0]).size());
    }

    @Test(expected = IOException.class)
    public void http200JsonErrorBodyThrowsInsteadOfReturningEmpty() throws Exception {
        Danmaku.parseProto("{\"code\":-412,\"message\":\"request was banned\"}".getBytes("UTF-8"));
    }

    @Test(expected = IOException.class)
    public void nonXmlHtmlAsciiTextThrows() throws Exception {
        Danmaku.parseProto("Bad Gateway: upstream connect error".getBytes("UTF-8"));
    }

    @Test
    public void htmlDoctypeAndXmlErrorPagesRejectedBySegmentParser() throws Exception {
        String[] badBodies = {
                "<!DOCTYPE html><html><head><title>412</title></head><body>risk control</body></html>",
                "<html><body>nginx error</body></html>",
                "  \n<?xml version=\"1.0\"?>\n<html><body>proxy error</body></html>",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Error><Code>AccessDenied</Code></Error>",
                "<!DOCTYPE HTML PUBLIC \"-//W3C//DTD HTML 4.01//EN\">"
        };
        for (String body : badBodies) {
            try {
                Danmaku.parseSegmentPayload(body.getBytes("UTF-8"));
                fail("expected IOException for HTML/XML error body: " + body.substring(0, Math.min(25, body.length())));
            } catch (java.io.IOException expected) {
                // 预期抛错触发上层 list.so 回退
            }
        }
    }

    @Test
    public void danmakuXmlEnvelopeCheckOnlyAcceptsRootI() {
        org.junit.Assert.assertTrue(Danmaku.isDanmakuXmlEnvelope(
                "<i><chatserver>chat.bilibili.com</chatserver></i>".getBytes()));
        org.junit.Assert.assertTrue(Danmaku.isDanmakuXmlEnvelope(
                "\n  <?xml version=\"1.0\" encoding=\"UTF-8\"?><!-- header --><i>".getBytes()));
        // 带 UTF-8 BOM 的 <i> 根也接受
        byte[] bomI = new byte[8];
        byte[] tail = "<i>".getBytes();
        bomI[0] = (byte) 0xEF; bomI[1] = (byte) 0xBB; bomI[2] = (byte) 0xBF;
        System.arraycopy(tail, 0, bomI, 3, tail.length);
        org.junit.Assert.assertTrue(Danmaku.isDanmakuXmlEnvelope(bomI));

        org.junit.Assert.assertFalse(Danmaku.isDanmakuXmlEnvelope("<item>".getBytes()));
        org.junit.Assert.assertFalse(Danmaku.isDanmakuXmlEnvelope("<i2>".getBytes()));
        org.junit.Assert.assertFalse(Danmaku.isDanmakuXmlEnvelope("<i".getBytes()));
        org.junit.Assert.assertFalse(Danmaku.isDanmakuXmlEnvelope("</i>".getBytes()));
    }

    @Test
    public void protoTagNewlineFollowedByByte60IsNotMisclassifiedAsXml() throws Exception {
        // 构造首元素编码体长度恰好 60（0x3C='<''）：字节序为 [0x0A('\n'), 0x3C('<'), ...]
        // 旧 looksLikeXml 跳过换行后会把 0x3C 当 '<' 误判成 XML。
        byte[] crafted = null;
        for (int pad = 0; pad < 80; pad++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < pad; k++) sb.append('a');
            byte[] e = elem(42_000L, sb.toString());
            if ((e[0] & 0xFF) == 0x0A && (e[1] & 0xFF) == 60) {
                crafted = e;
                break;
            }
        }
        org.junit.Assert.assertNotNull("未能构造长度 60 的 elem 样本", crafted);
        List<Danmaku.Item> out = Danmaku.parseSegmentPayload(crafted);
        assertEquals(1, out.size());
        assertEquals(42_000L, out.get(0).timeMs);
    }

    @Test
    public void segmentPayloadSortsProtobufResultWithoutXmlParser() throws Exception {
        byte[] later = elem(90_000L, "后段弹幕");
        byte[] earlier = elem(10_000L, "前段弹幕");
        byte[] joined = new byte[later.length + earlier.length];
        System.arraycopy(later, 0, joined, 0, later.length);
        System.arraycopy(earlier, 0, joined, later.length, earlier.length);
        List<Danmaku.Item> out = Danmaku.parseSegmentPayload(joined);
        assertEquals(2, out.size());
        assertEquals(10_000L, out.get(0).timeMs);
        assertEquals(90_000L, out.get(1).timeMs);
    }

    @Test
    public void leadingNewlineXmlFallsBackFromProtoToXmlBranch() throws Exception {
        byte[] xml = "\n<?xml version=\"1.0\" encoding=\"UTF-8\"?><i><d p=\"1,1,25,16777215,0,0,0,0\">hi</d></i>"
                .getBytes("UTF-8");
        org.junit.Assert.assertTrue("前导换行 + 合法 <i> 信封应识别为 XML 载荷",
                Danmaku.isDanmakuXmlPayload(xml));
        org.junit.Assert.assertFalse("前导换行 + HTML 错误页不应识别为 XML 载荷",
                Danmaku.isDanmakuXmlPayload("\n<html><body>proxy error</body></html>".getBytes("UTF-8")));
        try {
            Danmaku.parseSegmentPayload(xml);
        } catch (IOException e) {
            fail("leading-newline XML must not fail as protobuf: " + e.getMessage());
        } catch (RuntimeException expected) {
            // JVM 单测的 android.util.Xml 是桩实现，进入 parseXml 后可能抛运行时异常；关键是不能抛 IOException 走错分支
        }
    }

    @Test(expected = IOException.class)
    public void truncatedLengthDelimitedFieldThrows() throws Exception {
        Danmaku.parseProto(new byte[]{0x0A, 0x05, 0x01, 0x02});
    }

    @Test
    public void zeroTagAndInvalidWireTypeRejected() {
        byte[] hugeTag = new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x01};   // 64 位全 1，截断 int 不得绕过
        for (byte[] bad : new byte[][]{{0x00}, {0x0B}, hugeTag}) {
            try {
                Danmaku.parseProto(bad);
                fail("expected IOException for bytes[0]=" + (bad[0] & 0xFF));
            } catch (IOException expected) {
                // 预期抛错
            }
        }
    }
}
