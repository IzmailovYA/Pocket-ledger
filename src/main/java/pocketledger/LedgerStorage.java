package pocketledger;

import java.util.Map;

public interface LedgerStorage {
    Map<String, String> fetchAccounts();
    void flushAccounts(Map<String, String> registry);
    void writeSnapshot(String alias, PurseBook book);
    PurseBook readSnapshot(String alias);
    void dumpTextReport(String targetFile, String payload);
    void deleteSnapshot(String alias);
    void exportToCsv(String targetFile, PurseBook book);
    int importFromCsv(String sourceFile, PurseBook book);
}
