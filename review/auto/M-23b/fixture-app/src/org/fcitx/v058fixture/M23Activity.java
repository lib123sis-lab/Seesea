package org.fcitx.v058fixture;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * M-23b device fixture: a deterministic editable field that reports its exact text, selection
 * and composing span to both the screen and logcat (tag M23Fixture). It never commits or edits
 * the text itself, so the IME session contract can be observed without a third-party editor.
 */
public class M23Activity extends Activity {
    private static final String TAG = "M23Fixture";
    private EditText editor;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 96, 48, 48);
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("M-23b device fixture");
        title.setTextSize(22);
        title.setTextColor(Color.BLACK);
        root.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setTextSize(15);
        status.setTextColor(Color.DKGRAY);
        status.setText("text=[] composing=[] sel=[0,0]");
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button show = new Button(this);
        show.setText("SHOW KEYBOARD");
        show.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { showKeyboard(); }
        });
        buttons.addView(show, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button clear = new Button(this);
        clear.setText("CLEAR");
        clear.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                editor.setText("");
                showKeyboard();
                publish();
            }
        });
        buttons.addView(clear, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(buttons, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        editor = new EditText(this);
        editor.setSingleLine(false);
        editor.setMinLines(3);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setTextSize(24);
        editor.setHint("type here");
        editor.setInputType(EditorInfo.TYPE_CLASS_TEXT
                | EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
                | EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(editor, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { publish(); }
        });

        setContentView(root);
        editor.requestFocus();
        editor.postDelayed(new Runnable() {
            @Override public void run() {
                showKeyboard();
                publish();
            }
        }, 400);
    }

    private void showKeyboard() {
        editor.requestFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.showSoftInput(editor, InputMethodManager.SHOW_FORCED);
        }
    }

    private void publish() {
        Editable e = editor.getText();
        String text = e == null ? "" : e.toString();
        int composingStart = -1;
        int composingEnd = -1;
        if (e != null) {
            for (Object span : e.getSpans(0, e.length(), Object.class)) {
                if ((e.getSpanFlags(span) & Spanned.SPAN_COMPOSING) != 0) {
                    composingStart = e.getSpanStart(span);
                    composingEnd = e.getSpanEnd(span);
                    break;
                }
            }
        }
        String state = "text=[" + text + "] composing=["
                + (composingStart < 0 ? "" : composingStart + "," + composingEnd)
                + "] sel=[" + editor.getSelectionStart() + "," + editor.getSelectionEnd() + "]";
        if (status != null) status.setText(state);
        Log.i(TAG, state);
    }
}
