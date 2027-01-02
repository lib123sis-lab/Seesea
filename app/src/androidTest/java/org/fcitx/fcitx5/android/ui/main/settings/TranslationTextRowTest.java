// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import org.fcitx.fcitx5.android.R;
import org.junit.Test;

public class TranslationTextRowTest {
    @Test public void wrapsAroundActionsWithoutEditingText() {
        android.app.Instrumentation host = InstrumentationRegistry.getInstrumentation();
        host.runOnMainSync(() -> check(host.getTargetContext()));
    }

    static void check(Context base) {
        String[] samples = {
            "请问这附近有没有可以吃早饭的地方？我们想知道附近的咖啡馆几点开始营业，如果可以的话，能否告诉我从这里乘坐公共汽车怎么去中央车站？谢谢您的帮助！",
            "Could you please tell me how to get to the nearest railway station and where I can buy a train ticket for tomorrow morning? Thank you very much for helping me with the directions.",
            "第一行\n这是第二行，这一行比较长，从第三行开始应该可以使用右侧空出来的位置，继续输入也不要影响任何操作按钮的位置，换行需要保留。",
            "短\n短\n第三行内容可以利用全部空间，一直到最右边才应该换行。第四行和第五行同样应该使用整个宽度来显示所有的文字。",
            "翻译👋🏼看看这个测试，带有组合字符和标点的句子，再来测试一下多行排版。This is a longer translation that includes both numbers and emojis. 2027 📷",
            "هل يمكن أن تخبرني من فضلك كيف يمكنني الوصول إلى أقرب محطة قطار وأين يمكنني شراء تذكرة سفر للغد؟ شكرا جزيلا لمساعدتك"
        };
        for (float scale : new float[]{0.85f, 1f, 1.4f}) {
            Configuration cfg = new Configuration(base.getResources().getConfiguration());
            cfg.fontScale = scale;
            Context ctx = new ContextThemeWrapper(base.createConfigurationContext(cfg), android.R.style.Theme_Material_Light);
            View root = LayoutInflater.from(ctx).inflate(R.layout.hy_direction, null);
            TextView input = root.findViewById(R.id.hy_inline_input);
            TextView output = root.findViewById(android.R.id.summary);
            View submit = root.findViewById(R.id.hy_submit);
            View camera = root.findViewById(R.id.hy_camera);
            View listen = root.findViewById(R.id.hy_listen);
            listen.setVisibility(View.VISIBLE);
            for (int dp : new int[]{320, 412, 600}) {
                int w = Math.round(dp * ctx.getResources().getDisplayMetrics().density);
                input.setText("");
                measure(root, w);
                Rect before = bounds(submit), photo = bounds(camera);
                for (String sample : samples) {
                    input.setText(sample);
                    output.setText(sample);
                    measure(root, w);
                    if (!before.equals(bounds(submit)) || !photo.equals(bounds(camera)))
                        throw new AssertionError("Actions moved");
                    checkText(input, sample, submit);
                    checkText(output, sample, listen);
                    EditText edit = (EditText) input;
                    edit.setSelection(0, sample.length());
                    if (!edit.getText().subSequence(edit.getSelectionStart(), edit.getSelectionEnd()).toString().equals(sample))
                        throw new AssertionError("Selection changed");
                    edit.getText().replace(0, edit.length(), "短句");
                    measure(root, w);
                    if (edit.getLineCount() != 1 || !edit.getText().toString().equals("短句"))
                        throw new AssertionError("Deleting left a wrap");
                }
            }
        }
    }

    private static void checkText(TextView view, String value, View action) {
        if (!view.getText().toString().equals(value)) throw new AssertionError("Text changed");
        Layout layout = view.getLayout();
        int room = bounds(action).left - bounds(view).left - view.getCompoundPaddingLeft();
        for (int i = 0; i < Math.min(2, layout.getLineCount()); i++) {
            int end = layout.getLineEnd(i);
            while (end > layout.getLineStart(i) && Character.isWhitespace(value.charAt(end-1))) end--;
            int start = layout.getLineStart(i);
            int advance = Math.round(view.getPaint().measureText(value, start, end));
            if (advance > room + 1)
                throw new AssertionError("Covered line " + i + " width " + advance + "/" + room + " " + value.substring(start, end));
        }
        if (value.startsWith("短\n短") && action.getId() == R.id.hy_submit) {
            int advance = Math.round(view.getPaint().measureText(value, layout.getLineStart(2), layout.getLineEnd(2)));
            if (advance <= room || bounds(view).top + view.getTotalPaddingTop() + layout.getLineTop(2) < bounds(action).bottom)
                throw new AssertionError("Third line did not clear the buttons");
        }
    }

    private static void measure(View root, int width) {
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        root.layout(0, 0, width, root.getMeasuredHeight());
    }

    private static Rect bounds(View view) {
        Rect box = new Rect(0, 0, view.getWidth(), view.getHeight());
        View root = view.getRootView();
        ((android.view.ViewGroup) root).offsetDescendantRectToMyCoords(view, box);
        return box;
    }
}
