package com.terminalfinder.local;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;

        SharedPreferences prefs = context.getSharedPreferences(FinderService.PREF, Context.MODE_PRIVATE);
        if (!FinderService.shouldRun(prefs)) return;

        try {
            FinderService.requestStart(context, action);
        } catch (RuntimeException error) {
            Log.w(FinderService.LOG_TAG, "Finder service could not resume after " + action, error);
        }
    }
}
