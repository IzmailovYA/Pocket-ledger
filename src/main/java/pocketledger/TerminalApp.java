package pocketledger;

import java.util.Scanner;


public class TerminalApp {
    private static final Scanner reader = new Scanner(System.in);
    private static final CapitalService service = new CapitalService();

    public static void main(String[] args) {
        // Регистрируем перехватчик завершения JVM: при закрытии консоли кошелёк сохранится автоматически
        Runtime.getRuntime().addShutdownHook(new Thread(service::closeSession));

        // Главный цикл обработки команд
        while (true) {
            if (!service.hasActiveSession()) {
                if (!guestLoop()) break;
            } else {
                if (!memberLoop()) break;
            }
        }
    }

    /** Меню для неавторизованного пользователя (вход и регистрация)
        @return false, если пользователь выбрал выход из программы
     */

    private static boolean guestLoop() {
        System.out.print("""
               
                === POCKET LEDGER ===
                1. Войти в кошелёк
                2. Создать профиль
                0. Выход
                Команда:\s""");

        switch (reader.nextLine().trim()) {
            case "1" -> {
                String alias = promptString("Логин: ");
                String secret = promptString("Пароль: ");
                if (alias != null && secret != null) {
                    service.openSession(alias, secret);
                }
            }
            case "2" -> {
                String alias = promptString("Придумайте логин: ");
                String secret = promptString("Придумайте пароль: ");
                if (alias != null && secret != null) {
                    service.enrollUser(alias, secret);
                }
            }
            case "0" -> {
                System.out.println("Завершение работы.");
                return false;
            }
            default -> System.out.println("[Ошибка] Неизвестная команда.");
        }
        return true;
    }

    /**
      Главное меню управления финансами для авторизованного пользователя
      @return false, если пользователь выбрал завершение работы приложения
     */

    private static boolean memberLoop() {
        System.out.print("""
                
                === КОШЕЛЁК [%s] ===
                1. Записать доход
                2. Записать расход
                3. Установить бюджет на статью
                4. Показать сводку (экран или файл)
                5. Подсчитать по выбранным статьям
                6. Перевести другому пользователю
                7. Сменить пользователя
                8. Удалить текущий профиль
                9. Управление бюджетами и статьями
                0. Выйти из программы
                Команда:\s""".formatted(service.currentAlias()));

        switch (reader.nextLine().trim()) {
            case "1" -> {
                String art = promptString("Статья дохода: ");
                Double vol = promptPositiveDouble("Сумма: ");
                if (art != null && vol != null) {
                    System.out.print("Примечание (необязательно): ");
                    service.recordIncome(art, vol, reader.nextLine().trim());
                }
            }
            case "2" -> {
                String art = promptString("Статья расхода: ");
                Double vol = promptPositiveDouble("Сумма: ");
                if (art != null && vol != null) {
                    System.out.print("Примечание (необязательно): ");
                    service.recordExpense(art, vol, reader.nextLine().trim());
                }
            }
            case "3" -> {
                String art = promptString("Статья расхода: ");
                Double cap = promptPositiveDouble("Потолок бюджета: ");
                if (art != null && cap != null) {
                    service.updateCeiling(art, cap);
                }
            }
            case "4" -> {
                String summary = service.buildSummary();
                System.out.print("Куда вывести? (1 - в терминал, 2 - в файл): ");
                String target = reader.nextLine().trim();
                if ("1".equals(target)) {
                    System.out.println("\n" + summary);
                } else if ("2".equals(target)) {
                    System.out.print("Имя файла (Enter для summary.txt): ");
                    String path = reader.nextLine().trim();
                    service.exportSummary(path.isEmpty() ? "summary.txt" : path, summary);
                } else {
                    System.out.println("[Ошибка] Введите 1 или 2.");
                }
            }
            case "5" -> {
                String line = promptString("Введите статьи через запятую: ");
                if (line != null) {
                    service.inspectArticles(line.split(","));
                }
            }
            case "6" -> {
                String peer = promptString("Логин получателя: ");
                Double vol = promptPositiveDouble("Сумма перевода: ");
                if (peer != null && vol != null) {
                    System.out.print("Примечание (необязательно): ");
                    service.remitToPeer(peer, vol, reader.nextLine().trim());
                }
            }
            case "7" -> service.closeSession();

            case "8" -> {
                System.out.print("Вы уверены? Все операции будут стёрты (да/нет): ");
                if ("да".equalsIgnoreCase(reader.nextLine().trim())) {
                    String secret = promptString("Введите пароль для подтверждения: ");
                    if (secret != null) {
                        service.removeCurrentUser(secret);
                    }
                } else {
                    System.out.println("[Инфо] Удаление отменено.");
                }
            }

            case "9" -> {
                System.out.print("""
                        
                        --- Редактирование ---
                        1. Удалить лимит бюджета по статье
                        2. Переименовать статью (категорию)
                        Выберите действие:\s""");

                String subChoice = reader.nextLine().trim();
                if ("1".equals(subChoice)) {
                    String art = promptString("Введите название статьи для снятия лимита: ");
                    if (art != null) {
                        service.deleteCeiling(art);
                    }
                } else if ("2".equals(subChoice)) {
                    String oldArt = promptString("Текущее название статьи: ");
                    String newArt = promptString("Новое название статьи: ");
                    if (oldArt != null && newArt != null) {
                        service.renameCategory(oldArt, newArt);
                    }
                } else {
                    System.out.println("[Ошибка] Выберите 1 или 2.");
                }
            }
            case "10" -> {
                System.out.print("""
                        
                        --- CSV Экспорт / Импорт ---
                        1. Экспортировать операции в CSV
                        2. Импортировать операции из CSV
                        Выберите действие:\s""");
                String csvChoice = reader.nextLine().trim();
                if ("1".equals(csvChoice)) {
                    System.out.print("Имя файла (Enter для operations.csv): ");
                    String path = reader.nextLine().trim();
                    service.exportOperationsCsv(path.isEmpty() ? "operations.csv" : path);
                } else if ("2".equals(csvChoice)) {
                    String path = promptString("Введите путь к CSV-файлу: ");
                    if (path != null) {
                        service.importOperationsCsv(path);
                    }
                } else {
                    System.out.println("[Ошибка] Выберите 1 или 2.");
                }
            }

            case "0" -> {
                service.closeSession();
                System.out.println("До свидания!");
                return false;
            }
            default -> System.out.println("[Ошибка] Неизвестная команда.");
        }
        return true;
    }

    // Запрашивает у пользователя непустую строку

    private static String promptString(String label) {
        System.out.print(label);
        String text = reader.nextLine().trim();
        if (text.isEmpty()) {
            System.out.println("[Ошибка] Поле не должно быть пустым.");
            return null;
        }
        return text;
    }

    // Запрашивает у пользователя положительное число с плавающей точкой и округляет его до 2 знаков после запятой

    private static Double promptPositiveDouble(String label) {
        System.out.print(label);
        try {
            // Заменяем запятую на точку для поддержки любого формата ввода (100,50 и 100.50)
            double num = Double.parseDouble(reader.nextLine().trim().replace(",", "."));
            if (num <= 0 || Double.isNaN(num) || Double.isInfinite(num)) {
                System.out.println("[Ошибка] Число должно быть больше нуля.");
                return null;
            }
            return Math.round(num * 100.0) / 100.0;
        } catch (NumberFormatException ex) {
            System.out.println("Ошибка. Введите корректное число.");
            return null;
        }
    }
}
