package io.github.pickleflow.it.cucumberspring;

import io.cucumber.java.After;
import io.cucumber.java.Before;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;

/**
 * Unpins what a scenario tagged @clean pinned once it ends, finding the board and the scenario's author through the
 * bean factory it is given: glue is found there as a bean, as in Cucumber's Spring backend.
 */
public class BoardHooks implements BeanFactoryAware {

    private BeanFactory beanFactory;

    @Override
    public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
        this.beanFactory = beanFactory;
    }

    @Before(value = "@clean", order = 100)
    public void boardIsThere() {
        if (beanFactory.getBean(NoteBoard.class).count() < 0) {
            throw new IllegalStateException("a board counts no fewer than no notes");
        }
    }

    @After(value = "@clean", order = 100)
    public void unpinWhatTheScenarioPinned() {
        long author = beanFactory.getBean(AuthorSteps.class).current().id();
        NoteBoard board = beanFactory.getBean(NoteBoard.class);
        board.unpinAllBy(author);
        if (!board.containing(author, "").isEmpty()) {
            throw new AssertionError("the notes of the scenario's author are still pinned");
        }
    }
}
