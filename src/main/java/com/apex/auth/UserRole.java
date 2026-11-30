package com.apex.auth;

/**
 * Institutional roles within ApexCore.
 */
public enum UserRole {
    /**
     * Quant Trader / Broker: Permitted to place and cancel orders, view order books, run NLP forecasting.
     */
    TRADER,

    /**
     * Risk & Compliance Officer: Permitted to trigger kill switches, resume circuit breakers, audit ledgers.
     */
    RISK_OFFICER,

    /**
     * Desk Supervisor / Admin: Unrestricted execution and administration privileges.
     */
    ADMIN
}
