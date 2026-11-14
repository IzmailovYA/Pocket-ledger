package pocketledger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;


 // Класс CapitalService Управляет авторизацией, операциями, переводами между пользователями, контролем лимитов и формированием отчётов.

public class CapitalService {
    // Ссылаемся на интерфейс хранилища, а не на конкретную реализацию
    private final LedgerStorage disk;
    // Реестр зарегистрированных пользователей (логин -> SHA-256 хэш)
    private final Map<String, String> registry;
    // Кэш загруженных в память кошельков для быстрого доступа при переводах
    private final Map<String, PurseBook> memoryPool = new HashMap<>();

    // Логин и кошелёк текущего авторизованного пользователя
    private String activeAlias;
    private PurseBook activeBook;

    /**
     * Конструктор по умолчанию (использует файловое хранилище DiskRepository).
     */
    public CapitalService() {
        this(new DiskRepository());
    }

    /**
     * Конструктор с внедрением зависимости хранилища (Dependency Injection).
     */
    public CapitalService(LedgerStorage storage) {
        this.disk = storage;
        this.registry = disk.fetchAccounts();
    }


    // Проверяет, авторизован ли кто-либо в текущей сессии.

    public boolean hasActiveSession() {
        return activeAlias != null;
    }

    // Возвращает логин текущего пользователя.

    public String currentAlias() {
        return activeAlias;
    }

    // Регистрирует нового пользователя и создаёт для него пустой файл кошелька.

    public void enrollUser(String alias, String secret) {
        if (registry.containsKey(alias)) {
            System.out.println("[Отклонено] Имя пользователя уже занято.");
            return;
        }
        registry.put(alias, makeDigest(secret));
        disk.flushAccounts(registry);
        disk.writeSnapshot(alias, new PurseBook());
        System.out.println("[Успех] Профиль '" + alias + "' зарегистрирован.");
    }

    // Выполняет вход пользователя и загружает его кошелёк в оперативную память.

    public void openSession(String alias, String secret) {
        if (!registry.containsKey(alias) || !registry.get(alias).equals(makeDigest(secret))) {
            System.out.println("[Отклонено] Неверный логин или пароль.");
            return;
        }
        activeAlias = alias;
        activeBook = memoryPool.computeIfAbsent(alias, disk::readSnapshot);
        System.out.println("[Сессия открыта] Добро пожаловать, " + alias + "!");
    }

    // Закрывает сессию и сохраняет актуальные данные кошелька на диск.

    public void closeSession() {
        if (activeAlias != null) {
            disk.writeSnapshot(activeAlias, activeBook);
            System.out.println("[Сохранено] Снимок кошелька '" + activeAlias + "' записан на диск.");
            activeAlias = null;
            activeBook = null;
        }
    }

     /* Безвозвратно удаляет текущего пользователя и его кошелёк после подтверждения пароля.
        @param secret пароль для подтверждения действия
        @return true, если профиль успешно удалён
      */
     public boolean removeCurrentUser(String secret) {
         if (activeAlias == null) {
             return false;
         }
         // Проверяем пароль перед необратимым удалением
         if (!registry.get(activeAlias).equals(makeDigest(secret))) {
             System.out.println("[Отклонено] Неверный пароль. Удаление отменено.");
             return false;
         }

         String aliasToDelete = activeAlias;

         // Сбрасываем активную сессию (без вызова closeSession, чтобы файл не записался заново)
         activeAlias = null;
         activeBook = null;

         // Удаляем данные из памяти, реестра и стираем файл с диска
         memoryPool.remove(aliasToDelete);
         registry.remove(aliasToDelete);
         disk.flushAccounts(registry);
         disk.deleteSnapshot(aliasToDelete);

         System.out.println("[Удалено] Профиль '" + aliasToDelete + "' и его кошелёк полностью удалены.");
         return true;
     }

    // Фиксирует поступление средств (доход) в активный кошелёк.

    public void recordIncome(String article, double volume, String remark) {
        activeBook.appendItem(new CashFlowItem(true, article, volume, remark));
        System.out.printf("[+] Поступление %.2f зачислено в статью '%s'.%n", volume, article);
    }

    // Фиксирует трату (расход) и запускает проверку бюджетных ограничений.

    public void recordExpense(String article, double volume, String remark) {
        activeBook.appendItem(new CashFlowItem(false, article, volume, remark));
        System.out.printf("[-] Трата %.2f списана по статье '%s'.%n", volume, article);
        auditCeilings(article);
    }

    // Устанавливает лимит расходов на статью и сразу проверяет, не превышен ли он уже.

    public void updateCeiling(String article, double cap) {
        activeBook.assignCeiling(article, cap);
        System.out.printf("[Лимит] Для статьи '%s' установлен потолок %.2f.%n", article, cap);
        auditCeilings(article);
    }

     // Удаляет бюджетное ограничение для указанной статьи расходов.

     public void deleteCeiling(String article) {
         if (activeBook.removeCeiling(article)) {
             System.out.printf("[Удалено] Лимит бюджета для статьи '%s' снят.%n", article.trim());
         } else {
             System.out.printf("[Ошибка] Для статьи '%s' не был установлен лимит бюджета.%n", article.trim());
         }
     }

     // Переименовывает статью расходов или доходов во всём кошельке пользователя.

     public void renameCategory(String oldArticle, String newArticle) {
         if (oldArticle.trim().equalsIgnoreCase(newArticle.trim())) {
             System.out.println("[Ошибка] Новое название совпадает со старым.");
             return;
         }
         if (activeBook.renameArticle(oldArticle, newArticle)) {
             System.out.printf("[Обновлено] Статья '%s' переименована в '%s'.%n",
                     oldArticle.trim(), newArticle.trim());
             // Проверяем лимиты, так как при слиянии двух категорий траты могли превысить потолок
             auditCeilings(newArticle.trim());
         } else {
             System.out.printf("[Ошибка] Статья '%s' не найдена в кошельке.%n", oldArticle.trim());
         }
     }

    /* Выполняет перевод средств другому пользователю по логину.
       Списывает расход у отправителя и начисляет доход получателю.
     */
    public void remitToPeer(String peerAlias, double volume, String remark) {
        if (peerAlias.equalsIgnoreCase(activeAlias)) {
            System.out.println("[Ошибка] Нельзя перевести средства самому себе.");
            return;
        }
        if (!registry.containsKey(peerAlias)) {
            System.out.println("[Ошибка] Получатель '" + peerAlias + "' не найден.");
            return;
        }
        if (activeBook.netBalance() < volume) {
            System.out.printf("[Ошибка] Недостаточно средств (текущий остаток: %.2f).%n", activeBook.netBalance());
            return;
        }

        // Записываем расход у отправителя
        activeBook.appendItem(new CashFlowItem(false, "Переводы", volume, "Получатель: " + peerAlias + " " + remark));

        // Загружаем кошелёк получателя, записываем доход и сразу сохраняем на диск
        PurseBook peerBook = memoryPool.computeIfAbsent(peerAlias, disk::readSnapshot);
        peerBook.appendItem(new CashFlowItem(true, "Переводы", volume, "Отправитель: " + activeAlias + " " + remark));
        disk.writeSnapshot(peerAlias, peerBook);

        System.out.printf("[Перевод] Сумма %.2f отправлена пользователю '%s'.%n", volume, peerAlias);
        auditCeilings("Переводы");
    }

    // Формирует подробный текстовый отчёт по балансу, статьям и остаткам бюджетов.

    public String buildSummary() {
        var builder = new StringBuilder();
        builder.append("=== СВОДКА ПО КОШЕЛЬКУ: ").append(activeAlias).append(" ===\n");
        builder.append(String.format("Текущий баланс: %.2f%n", activeBook.netBalance()));
        builder.append(String.format("Всего доходов:  %.2f%n", activeBook.calcIncomingSum()));
        builder.append(String.format("Всего расходов: %.2f%n%n", activeBook.calcOutgoingSum()));

        builder.append("Поступления по статьям:\n");
        var inMap = activeBook.aggregateByArticle(true);
        if (inMap.isEmpty()) {
            builder.append("  записей нет\n");
        } else {
            inMap.forEach((art, val) -> builder.append(String.format("  • %s: %.2f%n", art, val)));
        }

        builder.append("\nРасходы и бюджетные лимиты:\n");
        var outMap = activeBook.aggregateByArticle(false);
        var capsMap = activeBook.viewCeilings();

        // Объединяем статьи из расходов и статьи из бюджетов, чтобы показать даже те лимиты, по которым ещё не было трат
        var mergedArticles = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        mergedArticles.addAll(outMap.keySet());
        mergedArticles.addAll(capsMap.keySet());

        if (mergedArticles.isEmpty()) {
            builder.append("  записей нет\n");
        } else {
            for (String art : mergedArticles) {
                double spent = outMap.getOrDefault(art, 0.0);
                if (capsMap.containsKey(art)) {
                    double cap = capsMap.get(art);
                    builder.append(String.format("  • %s: потрачено %.2f | потолок %.2f | остаток %.2f%n",
                            art, spent, cap, cap - spent));
                } else {
                    builder.append(String.format("  • %s: потрачено %.2f | потолок не задан%n", art, spent));
                }
            }
        }
        return builder.toString();
    }

    // Передаёт сформированный отчёт на запись в файл.

    public void exportSummary(String fileName, String content) {
        disk.dumpTextReport(fileName, content);
    }

    // Подсчитывает доходы и расходы по списку выбранных пользователем статей

    public void inspectArticles(String[] articles) {
        var inMap = activeBook.aggregateByArticle(true);
        var outMap = activeBook.aggregateByArticle(false);
        double sumIn = 0;
        double sumOut = 0;

        System.out.println("\n--- Статистика по выбранным статьям ---");
        for (String raw : articles) {
            String art = raw.trim();
            if (art.isEmpty()) continue;

            if (!activeBook.articleExists(art)) {
                System.out.println("  [!] Статья '" + art + "' не найдена.");
            } else {
                double inc = inMap.getOrDefault(art, 0.0);
                double exp = outMap.getOrDefault(art, 0.0);
                sumIn += inc;
                sumOut += exp;
                System.out.printf("  • %s: приход = %.2f, расход = %.2f%n", art, inc, exp);
            }
        }
        System.out.printf("Итого по найденным -> Приход: %.2f | Расход: %.2f%n", sumIn, sumOut);
    }

    /**
      Проверяет два критических условия и выводит предупреждения в консоль
      1) превышение лимита бюджета по конкретной статье
      2) превышение общих расходов над общими доходами
      3) проверка на 80% порог лимита и уведомление о нулевом балансе
     */
    private void auditCeilings(String article) {
        var capsMap = activeBook.viewCeilings();
        if (capsMap.containsKey(article)) {
            double spent = activeBook.aggregateByArticle(false).getOrDefault(article, 0.0);
            double cap = capsMap.get(article);
            if (spent > cap) {
                System.out.printf("[ВНИМАНИЕ!] Превышен лимит по статье '%s'! Потрачено: %.2f, потолок: %.2f%n",
                        article, spent, cap);
            } else if (spent >= cap * 0.8) {
                System.out.printf("[ПРЕДУПРЕЖДЕНИЕ] Использовано %.0f%% бюджета по статье '%s' (%.2f из %.2f).%n",
                        (spent / cap) * 100, article, spent, cap);
            }
        }
        double balance = activeBook.netBalance();
        if (balance < 0) {
            System.out.println("[ВНИМАНИЕ!] Общие расходы превысили доходы!");
        } else if (balance == 0) {
            System.out.println("[ИНФО] Ваш текущий баланс равен 0.00.");
        }

    }

    // Вычисляет SHA-256 хэш пароля для безопасного хранения.

    private String makeDigest(String secret) {
        try {
            byte[] rawHash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(rawHash);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }
    // Выгружает все транзакции активного кошелька в CSV-файл.

    public void exportOperationsCsv(String fileName) {
        disk.exportToCsv(fileName, activeBook);
    }

    // Загружает операции из CSV-файла в активный кошелёк и проверяет бюджеты.

    public void importOperationsCsv(String fileName) {
        int count = disk.importFromCsv(fileName, activeBook);
        if (count >= 0) {
            System.out.println("[Успех] Импортировано операций из CSV: " + count);
            // Проверяем общий баланс после загрузки новых трат
            auditCeilings(null);
        }
    }
}
