package pocketledger;

import java.util.*;

//Кошелек пользователя, хранит все данные в оперативной памяти во время сессии.

public class PurseBook {
    // Хронологический журнал всех доходов и расходов
    private final List<CashFlowItem> journal = new ArrayList<>();

    // Карта бюджетных лимитов (статья -> максимальная сумма).
    // CASE_INSENSITIVE_ORDER объединяет категории независимо от регистра букв ("Еда" == "еда").
    private final Map<String, Double> ceilings = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    // Добавляет новую операцию в журнал кошелька.

    public void appendItem(CashFlowItem item) {
        journal.add(item);
    }

    // Устанавливает или обновляет бюджетный потолок для указанной статьи расходов.

    public void assignCeiling(String article, double cap) {
        ceilings.put(article.trim(), cap);
    }

    // Возвращает карту всех установленных бюджетных лимитов.

    public Map<String, Double> viewCeilings() {
        return ceilings;
    }

    // Возвращает полный список зафиксированных операций.

    public List<CashFlowItem> viewJournal() {
        return journal;
    }

    // Подсчитывает общую сумму всех поступлений (доходов).

    public double calcIncomingSum() {
        return journal.stream()
                .filter(CashFlowItem::incoming)
                .mapToDouble(CashFlowItem::volume)
                .sum();
    }

    // Подсчитывает общую сумму всех списаний (расходов).

    public double calcOutgoingSum() {
        return journal.stream()
                .filter(item -> !item.incoming())
                .mapToDouble(CashFlowItem::volume)
                .sum();
    }

    // Вычисляет текущий чистый баланс кошелька (доходы минус расходы).

    public double netBalance() {
        return calcIncomingSum() - calcOutgoingSum();
    }

    /**
      Группирует и суммирует операции по статьям для выбранного типа (доходы или расходы).

      @param incoming true для группировки доходов, false для группировки расходов
      @return карта вида "Статья -> Итоговая сумма"
     */

    public Map<String, Double> aggregateByArticle(boolean incoming) {
        Map<String, Double> grouped = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (CashFlowItem item : journal) {
            if (item.incoming() == incoming) {
                grouped.merge(item.article(), item.volume(), Double::sum);
            }
        }
        return grouped;
    }

    // Проверяет, встречается ли статья в лимитах или в истории операций кошелька

    public boolean articleExists(String article) {
        return ceilings.containsKey(article) ||
                journal.stream().anyMatch(item -> item.article().equalsIgnoreCase(article));
    }

    /**
     * Удаляет установленный бюджетный лимит для указанной статьи
     *
     * @return true, если лимит существовал и был удалён
     */

    public boolean removeCeiling(String article) {
        return ceilings.remove(article.trim()) != null;
    }

    /**
     * Переименовывает статью во всех зафиксированных операциях и в бюджетных лимитах
     *
     * @param oldArticle текущее название статьи
     * @param newArticle новое название статьи
     * @return true, если статья была найдена и переименована
     */

    public boolean renameArticle(String oldArticle, String newArticle) {
        String cleanOld = oldArticle.trim();
        String cleanNew = newArticle.trim();

        if (!articleExists(cleanOld)) {
            return false;
        }

        // 1. Обновляем название статьи во всех операциях журнала (создаём новые record с прежней датой)
        for (int i = 0; i < journal.size(); i++) {
            CashFlowItem item = journal.get(i);
            if (item.article().equalsIgnoreCase(cleanOld)) {
                journal.set(i, new CashFlowItem(
                        item.incoming(),
                        cleanNew,
                        item.volume(),
                        item.remark(),
                        item.stamp()
                ));
            }
        }

        // Если для старой статьи был установлен лимит бюджета — переносим его на новое имя
        Double existingCap = ceilings.remove(cleanOld);
        if (existingCap != null) {
            // Если у новой статьи уже был свой лимит, складываем их, иначе просто переносим
            ceilings.merge(cleanNew, existingCap, Double::sum);
        }

        return true;
    }
}
