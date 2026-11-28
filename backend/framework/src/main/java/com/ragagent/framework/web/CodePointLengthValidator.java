package com.ragagent.framework.web;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** {@link CodePointLength} 的校验器：按 Unicode 码点计数，{@code null} 通过。 */
public class CodePointLengthValidator implements ConstraintValidator<CodePointLength, CharSequence> {

    private int max;

    @Override
    public void initialize(CodePointLength annotation) {
        this.max = annotation.max();
    }

    @Override
    public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
        return value == null || value.codePoints().count() <= max;
    }
}
