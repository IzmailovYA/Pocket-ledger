package pocketledger;

import org.junit.jupiter.api.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.*;

class PocketLedgerTest {

    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream consoleCapture;
    private CapitalService service;

    @BeforeEach
    void setUp() throws IOException {
        // Очищаем рабочую директорию перед каждым тестом для полной изоляции
        cleanDirectory(Paths.get("ledger_snapshots"));

        // Перехватываем вывод System.out для проверки текстовых оповещений
        consoleCapture = new ByteArrayOutputStream();
        System.setOut(new PrintStream(consoleCapture, true, StandardCharsets.UTF_8));

        service = new CapitalService();
    }

    @AfterEach
    void tearDown() throws IOException {
        System.setOut(originalOut);
        cleanDirectory(Paths.get("ledger_snapshots"));
        Files.deleteIfExists(Paths.get("test_report.txt"));
        Files.deleteIfExists(Paths.get("test_ops.csv"));
        TerminalApp.setInputStream(System.in);
    }

    private String getConsoleOutput() {
        return consoleCapture.toString(StandardCharsets.UTF_8);
    }

    private void cleanDirectory(Path path) throws IOException {
        if (Files.exists(path)) {
            try (var walk = Files.walk(path)) {
                walk.sorted(Comparator.reverseOrder())
                        .map(Path::toFile)
                        .forEach(File::delete);
            }
        }
    }

    // ТЕСТЫ  КОШЕЛЬКА

    @Test
    @DisplayName("Расчёт чистого баланса при добавлении доходов и расходов")
    void testPurseBookNetBalance() {
        PurseBook book = new PurseBook();
        book.appendItem(new CashFlowItem(true, "Зарплата", 100000.0, "Аванс"));
        book.appendItem(new CashFlowItem(false, "Аренда", 35000.0, "Квартира"));
        book.appendItem(new CashFlowItem(false, "Еда", 5000.0, "Супермаркет"));

        assertEquals(100000.0, book.calcIncomingSum(), 0.01);
        assertEquals(40000.0, book.calcOutgoingSum(), 0.01);
        assertEquals(60000.0, book.netBalance(), 0.01);
    }

    @Test
    @DisplayName("Регистронезависимая группировка сумм по статьям ('Еда' и 'еда')")
    void testCaseInsensitiveCategoryGrouping() {
        PurseBook book = new PurseBook();
        book.appendItem(new CashFlowItem(false, "Еда", 1200.50, ""));
        book.appendItem(new CashFlowItem(false, "еда", 799.50, ""));
        book.appendItem(new CashFlowItem(false, "ЕДА", 500.00, ""));

        var grouped = book.aggregateByArticle(false);
        assertEquals(1, grouped.size());
        assertEquals(2500.00, grouped.get("еда"), 0.01);
    }

    @Test
    @DisplayName("Установка и обновление бюджетного лимита по статье")
    void testAssignAndUpdateCeiling() {
        PurseBook book = new PurseBook();
        book.assignCeiling("Транспорт", 3000.0);
        assertEquals(3000.0, book.viewCeilings().get("транспорт"), 0.01);

        book.assignCeiling("ТРАНСПОРТ", 4500.0);
        assertEquals(4500.0, book.viewCeilings().get("Транспорт"), 0.01);
    }

    @Test
    @DisplayName("Проверка наличия статьи в кошельке (в операциях и в лимитах)")
    void testArticleExistsCheck() {
        PurseBook book = new PurseBook();
        book.assignCeiling("Здоровье", 10000.0);
        book.appendItem(new CashFlowItem(true, "Фриланс", 15000.0, ""));

        assertTrue(book.articleExists("здоровье"));
        assertTrue(book.articleExists("фриланс"));
        assertFalse(book.articleExists("Путешествия"));
    }

    // АВТОРИЗАЦИЯ

    @Test
    @DisplayName("Успешная регистрация и вход нового пользователя")
    void testEnrollAndOpenSession() {
        service.enrollUser("alex", "pass123");
        assertFalse(service.hasActiveSession());

        service.openSession("alex", "pass123");
        assertTrue(service.hasActiveSession());
        assertEquals("alex", service.currentAlias());
    }

    @Test
    @DisplayName("Отклонение повторной регистрации с уже занятым логином")
    void testDuplicateEnrollmentRejected() {
        service.enrollUser("maria", "secret1");
        consoleCapture.reset();

        service.enrollUser("maria", "secret2");
        assertTrue(getConsoleOutput().contains("[Отклонено] Имя пользователя уже занято."));
    }

    @Test
    @DisplayName("Отклонение входа при неверном пароле")
    void testOpenSessionWithWrongPassword() {
        service.enrollUser("ivan", "correctPass");
        consoleCapture.reset();

        service.openSession("ivan", "wrongPass");
        assertFalse(service.hasActiveSession());
        assertTrue(getConsoleOutput().contains("[Отклонено] Неверный логин или пароль."));
    }

    @Test
    @DisplayName("Отклонение входа для несуществующего пользователя")
    void testOpenSessionNonExistentUser() {
        service.openSession("ghost", "12345");
        assertFalse(service.hasActiveSession());
        assertTrue(getConsoleOutput().contains("[Отклонено] Неверный логин или пароль."));
    }

    // ОПЕРАЦИИ И ОПОВЕЩЕНИЯ

    @Test
    @DisplayName("Оповещение при превышении лимита бюджета по конкретной статье")
    void testAlertOnCategoryCeilingExceeded() {
        service.enrollUser("user1", "123");
        service.openSession("user1", "123");
        service.recordIncome("Зарплата", 50000.0, "");
        service.updateCeiling("Кафе", 2000.0);
        consoleCapture.reset();

        service.recordExpense("Кафе", 2500.0, "Ужин");
        String out = getConsoleOutput();
        assertTrue(out.contains("[ВНИМАНИЕ!] Превышен лимит по статье 'Кафе'!"));
    }

    @Test
    @DisplayName("Оповещение при превышении общих расходов над общими доходами")
    void testAlertWhenExpensesExceedIncome() {
        service.enrollUser("user2", "123");
        service.openSession("user2", "123");
        service.recordIncome("Подарок", 1000.0, "");
        consoleCapture.reset();

        service.recordExpense("Одежда", 1500.0, "Куртка");
        assertTrue(getConsoleOutput().contains("[ВНИМАНИЕ!] Общие расходы превысили доходы!"));
    }

    @Test
    @DisplayName("Отсутствие ложных тревог, если траты укладываются в лимит и баланс положителен")
    void testNoAlertWhenWithinLimits() {
        service.enrollUser("user3", "123");
        service.openSession("user3", "123");
        service.recordIncome("Зарплата", 30000.0, "");
        service.updateCeiling("Связь", 1000.0);
        consoleCapture.reset();

        service.recordExpense("Связь", 650.0, "Интернет");
        assertFalse(getConsoleOutput().contains("[ВНИМАНИЕ!]"));
    }

    // ПЕРЕВОДЫ МЕЖДУ ПОЛЬЗОВАТЕЛЯМИ

    @Test
    @DisplayName("Успешный перевод между двумя пользователями (списание и зачисление)")
    void testSuccessfulPeerTransfer() {
        service.enrollUser("sender", "111");
        service.enrollUser("receiver", "222");

        service.openSession("sender", "111");
        service.recordIncome("Зарплата", 10000.0, "");
        service.remitToPeer("receiver", 3500.0, "Долг за обед");
        assertTrue(service.buildSummary().contains("Текущий баланс: 6500,00") ||
                service.buildSummary().contains("Текущий баланс: 6500.00"));
        service.closeSession();

        // Проверяем баланс получателя
        service.openSession("receiver", "222");
        String receiverSummary = service.buildSummary();
        assertTrue(receiverSummary.contains("Текущий баланс: 3500,00") ||
                receiverSummary.contains("Текущий баланс: 3500.00"));
        assertTrue(receiverSummary.contains("Переводы"));
    }

    @Test
    @DisplayName("Запрет перевода при недостаточном балансе отправителя")
    void testTransferInsufficientFunds() {
        service.enrollUser("poorUser", "111");
        service.enrollUser("friend", "222");

        service.openSession("poorUser", "111");
        service.recordIncome("Подработка", 500.0, "");
        consoleCapture.reset();

        service.remitToPeer("friend", 1000.0, "Попытка");
        assertTrue(getConsoleOutput().contains("[Ошибка] Недостаточно средств"));
    }

    @Test
    @DisplayName("Запрет перевода самому себе")
    void testTransferToSelfRejected() {
        service.enrollUser("selfUser", "111");
        service.openSession("selfUser", "111");
        service.recordIncome("Бонус", 5000.0, "");
        consoleCapture.reset();

        service.remitToPeer("selfUser", 1000.0, "");
        assertTrue(getConsoleOutput().contains("[Ошибка] Нельзя перевести средства самому себе."));
    }

    @Test
    @DisplayName("Запрет перевода несуществующему получателю")
    void testTransferToUnknownPeerRejected() {
        service.enrollUser("alice", "111");
        service.openSession("alice", "111");
        service.recordIncome("Бонус", 5000.0, "");
        consoleCapture.reset();

        service.remitToPeer("unknown_bob", 500.0, "");
        assertTrue(getConsoleOutput().contains("[Ошибка] Получатель 'unknown_bob' не найден."));
    }

    // АНАЛИТИКА, ФАЙЛЫ И ПЕРСИСТЕНТНОСТЬ

    @Test
    @DisplayName("Подсчёт по нескольким выбранным статьям и уведомление о ненайденной статье")
    void testInspectMultipleArticlesWithMissingOne() {
        service.enrollUser("analyst", "123");
        service.openSession("analyst", "123");
        service.recordExpense("Еда", 1500.0, "");
        service.recordExpense("Такси", 800.0, "");
        consoleCapture.reset();

        service.inspectArticles(new String[]{"Еда", "Такси", "Кино"});
        String output = getConsoleOutput();

        assertTrue(output.contains("[!] Статья 'Кино' не найдена."));
        assertTrue(output.contains("Расход: 2300,00") || output.contains("Расход: 2300.00"));
    }

    @Test
    @DisplayName("Сохранение данных на диск при закрытии сессии и восстановление при новом входе")
    void testPersistenceAcrossSessions() {
        service.enrollUser("persistUser", "pass");
        service.openSession("persistUser", "pass");
        service.recordIncome("Дивиденды", 12000.0, "Акции");
        service.recordExpense("Книги", 2000.0, "Java 17");
        service.updateCeiling("Книги", 5000.0);
        service.closeSession();

        CapitalService freshService = new CapitalService();
        freshService.openSession("persistUser", "pass");
        String summary = freshService.buildSummary();

        assertTrue(summary.contains("Текущий баланс: 10000,00") || summary.contains("Текущий баланс: 10000.00"));
        assertTrue(summary.contains("Дивиденды"));
        assertTrue(summary.contains("потолок 5000,00") || summary.contains("потолок 5000.00"));
    }

    @Test
    @DisplayName("Выгрузка финансовой сводки в текстовый файл")
    void testExportSummaryToFile() throws IOException {
        service.enrollUser("reporter", "123");
        service.openSession("reporter", "123");
        service.recordIncome("Оклад", 45000.0, "");

        String report = service.buildSummary();
        service.exportSummary("test_report.txt", report);

        Path reportPath = Paths.get("test_report.txt");
        assertTrue(Files.exists(reportPath));
        String fileContent = Files.readString(reportPath);
        assertTrue(fileContent.contains("СВОДКА ПО КОШЕЛЬКУ: reporter"));
        assertTrue(fileContent.contains("Оклад"));
    }

    // ТЕСТЫ НОВЫХ ФУНКЦИЙ (УДАЛЕНИЕ И РЕДАКТИРОВАНИЕ)

    @Test
    @DisplayName("Снятие установленного бюджетного лимита по статье")
    void testDeleteCeiling() {
        service.enrollUser("budgetUser", "123");
        service.openSession("budgetUser", "123");
        service.updateCeiling("Развлечения", 5000.0);
        assertTrue(service.buildSummary().contains("потолок 5000,00") ||
                service.buildSummary().contains("потолок 5000.00"));

        service.deleteCeiling("Развлечения");
        String summaryAfter = service.buildSummary();
        assertFalse(summaryAfter.contains("потолок 5000"));
        assertTrue(getConsoleOutput().contains("[Удалено] Лимит бюджета для статьи 'Развлечения' снят."));
    }

    @Test
    @DisplayName("Переименование статьи расходов с сохранением операций и лимита")
    void testRenameCategory() {
        service.enrollUser("renameUser", "123");
        service.openSession("renameUser", "123");
        service.recordIncome("Зарплата", 30000.0, "");
        service.recordExpense("Фастфуд", 1200.0, "Бургер");
        service.updateCeiling("Фастфуд", 3000.0);

        service.renameCategory("Фастфуд", "Рестораны");
        String summary = service.buildSummary();

        assertFalse(summary.contains("Фастфуд"));
        assertTrue(summary.contains("Рестораны"));
        assertTrue(summary.contains("потрачено 1200,00") || summary.contains("потрачено 1200.00"));
        assertTrue(summary.contains("потолок 3000,00") || summary.contains("потолок 3000.00"));
    }

    @Test
    @DisplayName("Предупреждение при достижении 80% лимита бюджета и нулевом балансе")
    void testWarningAt80PercentAndZeroBalance() {
        service.enrollUser("warnUser", "123");
        service.openSession("warnUser", "123");
        service.recordIncome("Аванс", 1000.0, "");
        service.updateCeiling("Продукты", 1000.0);
        consoleCapture.reset();

        // Тратим 850 из 1000 (85% лимита)
        service.recordExpense("Продукты", 850.0, "Магазин");
        assertTrue(getConsoleOutput().contains("[ПРЕДУПРЕЖДЕНИЕ] Использовано 85% бюджета по статье 'Продукты'"));
        consoleCapture.reset();

        // Тратим оставшиеся 150 (баланс становится 0.00)
        service.recordExpense("Продукты", 150.0, "Хлеб");
        assertTrue(getConsoleOutput().contains("[ИНФО] Ваш текущий баланс равен 0.00."));
    }

    @Test
    @DisplayName("Успешное удаление текущего профиля и файла его кошелька с диска")
    void testRemoveCurrentUserSuccess() {
        service.enrollUser("tempUser", "mySecret");
        service.openSession("tempUser", "mySecret");
        service.recordIncome("Бонус", 5000.0, "");

        boolean deleted = service.removeCurrentUser("mySecret");

        assertTrue(deleted);
        assertFalse(service.hasActiveSession());
        assertFalse(Files.exists(Paths.get("ledger_snapshots/tempUser.snap")));

        // Повторный вход под удалённым логином должен быть невозможен
        service.openSession("tempUser", "mySecret");
        assertFalse(service.hasActiveSession());
    }

    @Test
    @DisplayName("Отмена удаления профиля при вводе неверного пароля")
    void testRemoveCurrentUserWrongPassword() {
        service.enrollUser("safeUser", "rightPass");
        service.openSession("safeUser", "rightPass");

        boolean deleted = service.removeCurrentUser("wrongPass");

        assertFalse(deleted);
        assertTrue(service.hasActiveSession());
        assertTrue(getConsoleOutput().contains("[Отклонено] Неверный пароль. Удаление отменено."));
    }
    @Test
    @DisplayName("Экспорт операций в CSV и обратный импорт в кошелёк другого пользователя")
    void testExportAndImportCsv() throws IOException {
        // 1. Создаём первого пользователя, записываем операции и выгружаем в CSV
        service.enrollUser("csvExporter", "123");
        service.openSession("csvExporter", "123");
        service.recordIncome("Зарплата", 50000.0, "Оклад");
        service.recordExpense("Транспорт", 1500.0, "Проездной");

        service.exportOperationsCsv("test_ops.csv");
        assertTrue(Files.exists(Paths.get("test_ops.csv")));
        service.closeSession();

        // 2. Создаём второго пользователя и импортируем ему сохранённый CSV-файл
        service.enrollUser("csvImporter", "123");
        service.openSession("csvImporter", "123");
        service.importOperationsCsv("test_ops.csv");

        String summary = service.buildSummary();
        assertTrue(summary.contains("Текущий баланс: 48500,00") ||
                summary.contains("Текущий баланс: 48500.00"));
        assertTrue(summary.contains("Зарплата"));
        assertTrue(summary.contains("Транспорт"));
    }

    @Test
    @DisplayName("Обработка ошибки при попытке импорта несуществующего CSV-файла")
    void testImportNonExistentCsvFile() {
        service.enrollUser("csvFailUser", "123");
        service.openSession("csvFailUser", "123");
        consoleCapture.reset();

        service.importOperationsCsv("missing_file_123.csv");
        assertTrue(getConsoleOutput().contains("[Ошибка] Файл не найден: missing_file_123.csv"));
    }

    @Test
    @DisplayName("Проверка вызова справки (help) через консольный интерфейс TerminalApp")
    void testCliHelpCommand() {
        // Имитируем ввод пользователем команды "help" и затем "0" (выход)
        String simulatedUserInput = "help\n0\n";
        TerminalApp.setInputStream(new ByteArrayInputStream(simulatedUserInput.getBytes(StandardCharsets.UTF_8)));

        // Запускаем главный метод приложения
        TerminalApp.main(new String[]{});

        String output = getConsoleOutput();
        assertTrue(output.contains("СПРАВКА POCKET LEDGER"));
        assertTrue(output.contains("Формат чисел:"));
        assertTrue(output.contains("Импорт и экспорт CSV:"));
        assertTrue(output.contains("Завершение работы."));
    }

}
