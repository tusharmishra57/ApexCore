package com.apex.ledger;

/**
 * Double-entry ledger entry type.
 * Every trade produces exactly one DEBIT and one CREDIT per account affected.
 */
public enum EntryType {
    DEBIT, CREDIT
}
