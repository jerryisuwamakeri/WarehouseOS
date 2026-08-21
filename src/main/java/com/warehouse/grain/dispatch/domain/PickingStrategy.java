package com.warehouse.grain.dispatch.domain;

/** Rule used to order candidate lots when building a pick list. */
public enum PickingStrategy {

    /**
     * First In, First Out. Picks the oldest intake first. Keeps stock rotating
     * evenly and is the right default when lots age at a similar rate.
     */
    FIFO,

    /**
     * First Expired, First Out. Picks the earliest expiry first. Preferred for
     * grain, because a wet lot received today can expire before a dry lot
     * received last season.
     */
    FEFO
}
