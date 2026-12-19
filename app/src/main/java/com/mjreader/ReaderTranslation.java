package com.mjreader;

import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.util.function.Consumer;

final class ReaderTranslation {
    @FunctionalInterface
    interface Engine {
        Runnable translate(String text, String source, String target, Consumer<String> result, Runnable failure);
    }

    private ReaderTranslation() {}

    static Runnable translate(String text, String source, String target, Consumer<String> result, Runnable failure) {
        Translator translator = Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(source).setTargetLanguage(target).build());
        translator.downloadModelIfNeeded()
                .continueWithTask(model -> {
                    if (!model.isSuccessful()) throw model.getException();
                    return translator.translate(text);
                }).addOnSuccessListener(result::accept).addOnFailureListener(error -> failure.run());
        return translator::close;
    }
}
