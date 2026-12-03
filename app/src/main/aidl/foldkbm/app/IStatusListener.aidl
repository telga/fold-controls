package foldkbm.app;

oneway interface IStatusListener {
    void onBlocked(long epoch, String reason);
}
