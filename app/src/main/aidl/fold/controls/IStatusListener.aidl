package fold.controls;

oneway interface IStatusListener {
    void onBlocked(long epoch, String reason);
}
