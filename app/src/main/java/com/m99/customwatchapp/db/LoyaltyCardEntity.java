package com.m99.customwatchapp.db;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Loyalty card / pass synced from Gadgetbridge (Catima or FossWallet).
 *
 * <p>Gadgetbridge's Bangle.js implementation sends the whole supported card set in one
 * {@code {"t":"cards","d":[...]}} message. Field names mirror that payload:
 * id, name, value, type, expiration, color, balance, note.</p>
 */
@Entity(tableName = "loyalty_cards", indices = {
        @Index(value = {"cardId"}),
        @Index(value = {"name"})
})
public class LoyaltyCardEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    /** Remote card identifier from the companion (Gadgetbridge/Catima integer id, as string). */
    public String cardId;

    public String name;

    /** Barcode value (or plain card number) to show at checkout. */
    public String value;

    /** Barcode type, e.g. CODE_39, EAN_13, QR_CODE. */
    public String type;

    /** Expiration as epoch seconds, exactly as sent by Gadgetbridge. */
    public Long expiration;

    /** ARGB color hint from the companion, if provided. */
    public Integer color;

    /** Balance/points label, already formatted by Gadgetbridge. */
    public String balance;

    public String note;

    /** Raw JSON object for this card (debugging / future fields). */
    public String rawJson;

    public long updatedTs;
}
