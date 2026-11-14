package pocketledger;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;

// Отвечает за сохранение и загрузку профилей,  снимков кошельков и текстовых отчётов на жёсткий диск

public class DiskRepository implements LedgerStorage {
    // Корневая директория для хранения файлов приложения
    private final Path folder = Paths.get("ledger_snapshots");
    // Файл со списком логинов и SHA-256 хэшей паролей
    private final Path accountsPath = folder.resolve("accounts.dat");

    public DiskRepository() {
        try {
            // Автоматически создаём папку хранения при первом запуске
            Files.createDirectories(folder);
        } catch (IOException ex) {
            System.out.println("Сбой инициализации папки хранения: " + ex.getMessage());
        }
    }

    // Загружает реестр зарегистрированных пользователей из файла

    public Map<String, String> fetchAccounts() {
        Map<String, String> registry = new HashMap<>();
        if (!Files.exists(accountsPath)) {
            return registry;
        }

        try {
            for (String row : Files.readAllLines(accountsPath)) {
                // Разделяем строку формата "логин:хэш_пароля"
                String[] chunks = row.split(":", 2);
                if (chunks.length == 2) {
                    registry.put(chunks[0], chunks[1]);
                }
            }
        } catch (IOException ex) {
            System.out.println("Ошибка чтения реестра аккаунтов: " + ex.getMessage());
        }
        return registry;
    }

    // Перезаписывает актуальный реестр пользователей на диск

    public void flushAccounts(Map<String, String> registry) {
        List<String> rows = new ArrayList<>();
        registry.forEach((alias, digest) -> rows.add(alias + ":" + digest));
        try {
            Files.write(accountsPath, rows);
        } catch (IOException ex) {
            System.out.println("Ошибка записи реестра аккаунтов: " + ex.getMessage());
        }
    }

    // Сохраняет состояние кошелька конкретного пользователя в файл "<логин>.snap"

    public void writeSnapshot(String alias, PurseBook book) {
        List<String> rows = new ArrayList<>();

        // Сначала записываем все установленные бюджетные лимиты с префиксом CAP
        book.viewCeilings().forEach((art, cap) -> rows.add("CAP;" + art + ";" + cap));

        // Затем записываем все финансовые операции с префиксом ITEM
        for (CashFlowItem item : book.viewJournal()) {
            // Экранируем точку с запятой в комментарии, чтобы не сломать формат CSV
            String cleanRemark = item.remark().replace(";", ",");
            rows.add("ITEM;" + item.incoming() + ";" + item.article() + ";" +
                    item.volume() + ";" + item.stamp() + ";" + cleanRemark);
        }

        try {
            Files.write(folder.resolve(alias + ".snap"), rows);
        } catch (IOException ex) {
            System.out.println("Ошибка сохранения снимка кошелька: " + ex.getMessage());
        }
    }

    // Восстанавливает кошелёк пользователя с диска при входе в систему.

    public PurseBook readSnapshot(String alias) {
        PurseBook book = new PurseBook();
        Path snapFile = folder.resolve(alias + ".snap");
        if (!Files.exists(snapFile)) {
            return book;
        }

        try {
            for (String row : Files.readAllLines(snapFile)) {
                String[] cols = row.split(";", -1);
                // Восстановление бюджетного лимита: CAP;статья;сумма
                if (cols.length >= 3 && "CAP".equals(cols[0])) {
                    book.assignCeiling(cols[1], Double.parseDouble(cols[2]));
                }
                // Восстановление операции: ITEM;доход_ли;статья;сумма;время;комментарий
                else if (cols.length >= 6 && "ITEM".equals(cols[0])) {
                    book.appendItem(new CashFlowItem(
                            Boolean.parseBoolean(cols[1]),
                            cols[2],
                            Double.parseDouble(cols[3]),
                            cols[5],
                            LocalDateTime.parse(cols[4])
                    ));
                }
            }
        } catch (Exception ex) {
            System.out.println("Ошибка чтения снимка (инициализирован пустой кошелёк): " + ex.getMessage());
        }
        return book;
    }

    // Выгружает готовый текстовый отчёт в указанный пользователем файл.

    public void dumpTextReport(String targetFile, String payload) {
        try {
            Files.writeString(Paths.get(targetFile), payload);
            System.out.println("[Готово] Сводка выгружена в файл: " + targetFile);
        } catch (IOException ex) {
            System.out.println("[Ошибка] Не удалось сохранить файл: " + ex.getMessage());
        }
    }

    // Удаляет файл снимка кошелька "<логин>.snap" с жёсткого диска.

    public void deleteSnapshot(String alias) {
        try {
            Files.deleteIfExists(folder.resolve(alias + ".snap"));
        } catch (IOException ex) {
            System.out.println("Ошибка удаления файла кошелька: " + ex.getMessage());
        }
    }
    /**
     * Экспортирует все операции текущего кошелька в формат CSV.
     */
    public void exportToCsv(String targetFile, PurseBook book) {
        List<String> lines = new ArrayList<>();
        // Заголовок таблицы CSV
        lines.add("Тип;Статья;Сумма;Дата;Примечание");

        for (CashFlowItem item : book.viewJournal()) {
            String typeLabel = item.incoming() ? "Доход" : "Расход";
            String cleanRemark = item.remark().replace(";", ",");
            lines.add(String.join(";",
                    typeLabel,
                    item.article(),
                    String.valueOf(item.volume()),
                    item.prettyStamp(),
                    cleanRemark
            ));
        }

        try {
            Files.write(Paths.get(targetFile), lines);
            System.out.println("[Готово] Операции экспортированы в CSV: " + targetFile);
        } catch (IOException ex) {
            System.out.println("[Ошибка] Не удалось записать CSV: " + ex.getMessage());
        }
    }

    /**
     * Импортирует операции из внешнего CSV-файла в переданный кошелёк.
     * Ожидаемый формат строк: Доход/Расход;Статья;Сумма;Примечание (заголовок пропускается)
     *
     * @return количество успешно загруженных операций
     */
    public int importFromCsv(String sourceFile, PurseBook book) {
        Path path = Paths.get(sourceFile);
        if (!Files.exists(path)) {
            System.out.println("[Ошибка] Файл не найден: " + sourceFile);
            return -1;
        }

        int importedCount = 0;
        try {
            List<String> lines = Files.readAllLines(path);
            for (String line : lines) {
                String trimmed = line.trim();
                // Пропускаем пустые строки и шапку таблицы
                if (trimmed.isEmpty() || trimmed.toLowerCase().startsWith("тип;")) {
                    continue;
                }

                String[] cols = trimmed.split(";", -1);
                if (cols.length >= 3) {
                    boolean isIncome = cols[0].trim().equalsIgnoreCase("Доход") ||
                            cols[0].trim().equalsIgnoreCase("income");
                    String article = cols[1].trim();
                    double volume = Double.parseDouble(cols[2].trim().replace(",", "."));
                    String remark = cols.length >= 5 ? cols[4].trim() : (cols.length == 4 ? cols[3].trim() : "");

                    if (!article.isEmpty() && volume > 0) {
                        book.appendItem(new CashFlowItem(isIncome, article, Math.round(volume * 100.0) / 100.0, remark));
                        importedCount++;
                    }
                }
            }
        } catch (Exception ex) {
            System.out.println("[Ошибка] Сбой при чтении CSV: " + ex.getMessage());
            return -1;
        }
        return importedCount;
    }

}
