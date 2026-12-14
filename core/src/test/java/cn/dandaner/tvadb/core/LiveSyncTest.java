package cn.dandaner.tvadb.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class LiveSyncTest {
    @Test
    public void appendOnlySendsNewTail() {
        var plan = AdbText.plan("你好", "你好世界");
        assertEquals(AdbText.SyncOp.APPEND, plan.op);
        assertEquals("世界", plan.text);
    }

    @Test
    public void deletingFromEndReplacesWholeField() {
        var plan = AdbText.plan("hello", "hell");
        assertEquals(AdbText.SyncOp.REPLACE, plan.op);
        assertEquals("hell", plan.text);
    }

    @Test
    public void middleEditReplacesWholeField() {
        var plan = AdbText.plan("abc", "axc");
        assertEquals(AdbText.SyncOp.REPLACE, plan.op);
        assertEquals("axc", plan.text);
    }

    @Test
    public void unchangedIsNoop() {
        assertEquals(AdbText.SyncOp.NONE, AdbText.plan("abc", "abc").op);
        assertEquals(AdbText.SyncOp.NONE, AdbText.plan(null, "").op);
        assertEquals(AdbText.SyncOp.NONE, AdbText.plan("", null).op);
    }

    @Test
    public void typingIntoEmptyFieldAppendsEverything() {
        var plan = AdbText.plan("", "a");
        assertEquals(AdbText.SyncOp.APPEND, plan.op);
        assertEquals("a", plan.text);
    }

    @Test
    public void parsesFocusedEditText() {
        String xml = "<?xml version='1.0' encoding='UTF-8'?><hierarchy>"
            + "<node class=\"android.widget.FrameLayout\" focused=\"false\" text=\"x\">"
            + "<node class=\"android.widget.EditText\" focused=\"false\" text=\"旧内容\" />"
            + "<node class=\"android.widget.EditText\" focused=\"true\" text=\"搜索 &amp; 你好\" />"
            + "</node></hierarchy>";
        assertEquals("搜索 & 你好", AdbText.parseFocusedText(xml));
    }

    @Test
    public void fallsBackToAnyEditText() {
        String xml = "<hierarchy><node class=\"android.widget.EditText\" text=\"框里的字\" /></hierarchy>";
        assertEquals("框里的字", AdbText.parseFocusedText(xml));
    }

    @Test
    public void returnsNullWhenNoTextField() {
        assertNull(AdbText.parseFocusedText("<hierarchy><node class=\"android.widget.TextView\" text=\"hi\" /></hierarchy>"));
        assertNull(AdbText.parseFocusedText(""));
        assertNull(AdbText.parseFocusedText("uiautomator: not found"));
    }
}
