<?php
namespace App\Http\Controllers;

use App\Http\Controllers\Controller;
use Illuminate\Http\Request;

class TestController extends Controller
{
    public function test(Request $request, $otherParam)
    {
        $validatedData = $request->validate([
            'upload1' => 'required|file|max:7812', // Compliant
            'upload2' => ['required', 'file', 'max:7812'], // Compliant
            'upload2' => ['required', 'file', 'max:7813'], // Noncompliant
            'upload3' => 'required|file|max:7813', // Noncompliant
            'upload4' => 'required|file|max:8000', // Noncompliant
            'upload5' => 'required|file', // Noncompliant
            'upload6' => ['required', 'file', 'max:10000', 'max:7812'], // Compliant - the tightest bound is below the threshold
        ]);

        $validatedData = $request->validateWithBag('test', [
            'upload1' => 'required|file|max:7812', // Compliant
            'upload2' => ['required', 'file', 'max:7812'], // Compliant
            'upload2' => ['required', 'file', 'max:7813'], // Noncompliant
            'upload3' => 'required|file|max:7813', // Noncompliant
            'upload4' => 'required|file|max:8000', // Noncompliant
            'upload5' => 'required|file', // Noncompliant
        ]);

        $request->validate(['upload2' => $unknown]); // Compliant
        $request->unknownValidateMethod(['upload2' => ['required', 'file', 'max:7813']]); // Compliant
        validate(['upload2' => ['required', 'file', 'max:7813']]); // Compliant
        $this->validate(['upload2' => ['required', 'file', 'max:7813']]); // Compliant
        $unknown->validate(['upload2' => ['required', 'file', 'max:7813']]); // Compliant
        $otherParam->validate(['upload2' => ['required', 'file', 'max:7813']]); // Compliant
        (new Something)->validate(['upload2' => ['required', 'file', 'max:7813']]); // Compliant

    }
}
