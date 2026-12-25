package app.focus.android;

interface IRadios {
    // Shizuku calls this transaction to stop the service process.
    void destroy() = 16777114;
    String turnOff(boolean bluetooth, boolean mobileData) = 1;
}
