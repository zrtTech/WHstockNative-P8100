package ru.whstock.app.core.scanner;

import android.os.SystemClock;
import android.view.KeyEvent;

public final class ScannerInputBuffer {
    public interface Listener {
        void onScanDetected(String code);
    }

    private static final long DEFAULT_TIMEOUT_MS = 500L;
    private static final int DEFAULT_MIN_LENGTH = 3;

    private final StringBuilder buffer = new StringBuilder();
    private final Listener listener;
    private long timeoutMs = DEFAULT_TIMEOUT_MS;
    private int minLength = DEFAULT_MIN_LENGTH;
    private long lastInputAt = 0L;

    public ScannerInputBuffer(Listener listener) {
        this.listener = listener;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public void setMinLength(int minLength) {
        this.minLength = minLength;
    }

    public boolean onKeyEvent(KeyEvent event) {
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }

        final long now = SystemClock.elapsedRealtime();
        if (lastInputAt > 0L && now - lastInputAt > timeoutMs) {
            buffer.setLength(0);
        }
        lastInputAt = now;

        final int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_TAB) {
            submit();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (buffer.length() > 0) {
                buffer.deleteCharAt(buffer.length() - 1);
            }
            return true;
        }

        final char value = (char) event.getUnicodeChar();
        if (!Character.isISOControl(value) && value != 0) {
            buffer.append(value);
            return true;
        }
        return false;
    }

    public void submitRaw(String raw) {
        if (raw == null) {
            return;
        }
        final String code = raw.trim();
        if (code.length() >= minLength) {
            listener.onScanDetected(code);
        }
    }

    private void submit() {
        final String code = buffer.toString().trim();
        buffer.setLength(0);
        if (code.length() >= minLength) {
            listener.onScanDetected(code);
        }
    }
}
