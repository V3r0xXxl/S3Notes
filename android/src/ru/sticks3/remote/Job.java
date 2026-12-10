package ru.sticks3.remote;

/** Фоновая задача: work() — в потоке ввода-вывода, done()/fail() — в главном потоке. */
public abstract class Job {
    public abstract void work() throws Exception;
    public void done() {}
    public void fail(Exception e) {}
}
