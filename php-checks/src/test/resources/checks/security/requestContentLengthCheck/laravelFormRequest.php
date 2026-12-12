<?php

use Illuminate\Foundation\Http\FormRequest;

class TestRequest extends FormRequest
{
    public function rules()
    {
        return [
            'upload1' => 'required|file|max:7812', // Compliant
            'upload2' => ['required', 'file', 'max:7812'], // Compliant
            'upload3' => 'required|file|max:7813', // Noncompliant
            'upload4' => 'required|file|max:8000', // Noncompliant
            'upload5' => 'required|file', // Noncompliant
        ];

        $config = ['upload3' => 'required|file|max:7813',]; // Noncompliant
        return $config;

        return $unknown;
    }

    public function notRules() {
      return ['upload3' => 'required|file|max:7813',]; // Compliant;
    }
}

class NotExtendingFormRequest {
    public function rules() {
      return ['upload3' => 'required|file|max:7813',]; // Compliant;
    }
}
