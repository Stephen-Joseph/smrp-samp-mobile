package com.nvidia.devtech;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.ContextWrapper;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

@SuppressLint("AppCompatCustomView")
public class CustomEditText extends EditText {
    private Context mContext = null;

    public CustomEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
        mContext = context;
    }

    public void SetBackListener(Context context) {
        mContext = context;
    }

    private NvEventQueueActivity resolveActivity() {
        Context ctx = mContext;
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof NvEventQueueActivity) {
                return (NvEventQueueActivity) ctx;
            }
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return ctx instanceof NvEventQueueActivity ? (NvEventQueueActivity) ctx : null;
    }

    @Override
    public boolean onKeyPreIme(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            NvEventQueueActivity activity = resolveActivity();
            if (activity != null) {
                activity.onEventBackPressed();
                return true;
            }
        }
        return false;
    }
}
