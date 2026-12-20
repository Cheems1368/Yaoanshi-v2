package com.yaoanshi.pharmacist;

import com.getcapacitor.BridgeActivity;
import android.os.Bundle;

public class MainActivity extends BridgeActivity {
    @Override public void onCreate(Bundle savedInstanceState) {
        registerPlugin(PharmacistNativePlugin.class);
        super.onCreate(savedInstanceState);
    }
}
